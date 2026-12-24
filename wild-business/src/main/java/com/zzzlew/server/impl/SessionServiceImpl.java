package com.zzzlew.server.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.spring.service.impl.ServiceImpl;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.zzzlew.domain.entity.Blueprint;
import com.zzzlew.domain.entity.ConversationSession;
import com.zzzlew.domain.entity.User;
import com.zzzlew.domain.vo.SessionSummaryVO;
import com.zzzlew.exception.BusinessException;
import com.zzzlew.mapper.*;
import com.zzzlew.security.AccessControl;
import com.zzzlew.security.ClientIdentity;
import com.zzzlew.security.SessionAccess;
import com.zzzlew.server.SessionService;
import com.zzzlew.server.AccountActivityService;
import com.zzzlew.utils.JsonData;
import com.zzzlew.utils.RedisState;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
@RequiredArgsConstructor
public class SessionServiceImpl extends ServiceImpl<SessionMapper, ConversationSession> implements SessionService {
    private static final int MAX_TURNS = 100;
    private static final Pattern CURSOR = Pattern.compile("([0-9]{1,19}):([A-Za-z0-9_-]{1,128})");
    private static final Set<String> DEFAULT_NAMES = Set.of("", "新建筑", "未命名建筑");

    private final BlueprintMapper blueprints;
    private final BuildingCategoryMapper categories;
    private final ConversationMessageMapper messages;
    private final AgentTurnMapper turns;
    private final SessionAccess access;
    private final AccountActivityService activity;
    private final TransactionTemplate transactions;
    private final RedisState redis;
    private final JsonData json;

    @Override
    public Object list(ClientIdentity actor, Integer limit, String cursor, String search, Integer category, String resume) {
        Long before = null;
        String beforeId = null;
        if (cursor != null) {
            Matcher matcher = CURSOR.matcher(cursor);
            if (!matcher.matches()) {
                throw new BusinessException(400, "无效的会话分页游标");
            }
            try {
                before = Long.valueOf(matcher.group(1));
            } catch (NumberFormatException error) {
                throw new BusinessException(400, "无效的会话分页游标");
            }
            beforeId = matcher.group(2);
        }
        if (resume != null && !resume.isEmpty()) {
            access.validate(resume);
        }
        boolean paged = limit != null || cursor != null || !search.isEmpty() || category != null || resume != null;
        int size = limit == null ? 20 : limit;
        SessionMapper.Filter filter = new SessionMapper.Filter(!actor.editor(), paged ? size + 1 : null, before,
                beforeId, search.strip().toLowerCase(Locale.ROOT), category);
        List<SessionMapper.Summary> rows = baseMapper.listSummaries(filter);
        if (!paged) {
            return rows.stream().map(this::summary).toList();
        }
        List<SessionMapper.Summary> page = rows.subList(0, Math.min(size, rows.size()));
        SessionMapper.Summary last = rows.size() > size ? page.get(page.size() - 1) : null;
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("items", page.stream().map(this::summary).toList());
        result.put("next_cursor", last == null ? null : last.getCreatedAt() + ":" + last.getSessionId());
        if (resume != null) {
            SessionMapper.Summary restored = resume.isEmpty() ? null : baseMapper.getSummary(resume, !actor.editor(), false);
            if (restored == null) {
                restored = baseMapper.getSummary(null, !actor.editor(), false);
            }
            if (restored != null) {
                result.put("resume_session", summary(restored));
            }
        }
        return result;
    }

    @Override
    @Transactional
    public Map<String, String> create(ClientIdentity actor) {
        AccessControl.requireEditor(actor);
        User user = activity.lockActive(actor.userId());
        String id = "session_" + UUID.randomUUID().toString().replace("-", "");
        access.ensure(id, user.getId());
        return Map.of("session_id", id);
    }

    @Override
    public SessionSummaryVO get(String id, ClientIdentity actor) {
        access.validate(id);
        SessionMapper.Summary row = baseMapper.getSummary(id, !actor.editor(), true);
        if (row == null) {
            throw new BusinessException(404, "会话不存在");
        }
        return summary(row);
    }

    @Override
    @Transactional
    public Map<String, String> update(String id, ClientIdentity actor, JsonNode body) {
        AccessControl.requireEditor(actor);
        access.validate(id);
        if (!body.isObject()) {
            throw new BusinessException(422, "会话更新必须是对象");
        }
        activity.lockActive(actor.userId());
        ConversationSession row = baseMapper.lockById(id);
        if (row == null) {
            throw new BusinessException(404, "会话不存在");
        }
        access.requireUnlocked(id);
        if (body.has("category_id")) {
            JsonNode type = body.get("category_id");
            if (!type.isNull() && (!type.isIntegralNumber() || !type.canConvertToInt() || type.intValue() <= 0)) {
                throw new BusinessException(400, "建筑标签无效");
            }
            Integer categoryId = type.isNull() ? null : type.intValue();
            if (categoryId != null && categories.lockExisting(categoryId) == null) {
                throw new BusinessException(400, "该建筑标签已不存在，请重新选择");
            }
            Blueprint latest = blueprints.latest(id);
            if (latest == null) {
                update(Wrappers.<ConversationSession>lambdaUpdate()
                        .eq(ConversationSession::getSessionId, id).set(ConversationSession::getCategoryId, categoryId));
            } else {
                blueprints.update(null, Wrappers.<Blueprint>lambdaUpdate().eq(Blueprint::getFilename, latest.getFilename())
                        .set(Blueprint::getCategoryId, categoryId));
            }
        }
        ObjectNode metadata = (ObjectNode) json.read(row.getMetadataJson());
        for (String field : List.of("name", "building_type")) {
            if (body.has(field)) {
                if (!body.get(field).isTextual() && !body.get(field).isNull()) {
                    throw new BusinessException(422, "会话名称和建筑类型必须是文本");
                }
                metadata.set(field, body.get(field));
            }
        }
        update(Wrappers.<ConversationSession>lambdaUpdate().eq(ConversationSession::getSessionId, id)
                .set(ConversationSession::getMetadataJson, json.write(metadata), "jdbcType=OTHER")
                .set(ConversationSession::getUpdatedAt, System.currentTimeMillis()));
        return Map.of("status", "ok");
    }

    @Override
    public Map<String, Object> delete(String id, ClientIdentity actor) {
        AccessControl.requireEditor(actor);
        access.validate(id);
        try (RedisState.Lease ignored = redis.tryLease("session:lock:" + id, Duration.ofSeconds(30),
                409, "当前会话正在处理其他操作，请稍后重试")) {
            return transactions.execute(status -> {
                User user = activity.lockActive(actor.userId());
                ConversationSession row = baseMapper.lockById(id);
                if (row == null) {
                    return Map.of("status", "deleted", "session_id", id, "blueprint_files", List.of());
                }
                List<String> filenames = blueprints.filenames(id);
                if (!filenames.isEmpty()) {
                    AccessControl.requireAdmin(user);
                }
                access.requireUnlocked(id);
                deleteGenerationRecords(id);
                access.markDeleted(id);
                if (!removeById(id)) {
                    throw new BusinessException(409, "会话删除失败，请稍后重试");
                }
                return Map.of("status", "deleted", "session_id", id, "blueprint_files", filenames);
            });
        }
    }

    private void deleteGenerationRecords(String id) {
        List<AgentTurnMapper.JobStatus> jobs = turns.lockJobStatuses(id);
        if (jobs.isEmpty()) return;
        for (AgentTurnMapper.JobStatus job : jobs) {
            if ("running".equals(job.getStatus()) || "waiting_review".equals(job.getStatus())) {
                throw new BusinessException(409, "会话仍有生成任务，请先停止任务或等待生成结束后删除");
            }
            if (redis.isLeased("generation:lease:" + job.getRequestId())) {
                throw new BusinessException(409, "生成任务正在收尾，请稍后重试删除");
            }
        }
        // 检查点以 generation:request_id 为 thread_id，与任务及事件在同一数据库事务中清理。
        if (turns.relationExists("wild_agent_checkpoints.checkpoint_writes")) {
            turns.deleteCheckpointWrites(id);
        }
        if (turns.relationExists("wild_agent_checkpoints.checkpoint_blobs")) {
            turns.deleteCheckpointBlobs(id);
        }
        if (turns.relationExists("wild_agent_checkpoints.checkpoints")) {
            turns.deleteCheckpoints(id);
        }
        turns.deleteJobEvents(id);
        turns.deleteJobs(id);
    }

    @Override
    public List<JsonNode> messages(String id, ClientIdentity actor) {
        if (access.visible(id, actor) == null) {
            return List.of();
        }
        return messages.listJson(id).stream().map(json::read).toList();
    }

    @Override
    @Transactional
    public Map<String, Object> appendMessages(String id, ClientIdentity actor, JsonNode body) {
        AccessControl.requireEditor(actor);
        User user = activity.lockActive(actor.userId());
        access.ensure(id, user.getId());
        Set<String> ids = new HashSet<>(messages.messageIds(id));
        int position = messages.lastPosition(id);
        Iterable<JsonNode> incoming = body.isArray() ? body : List.of(body);
        for (JsonNode message : incoming) {
            if (!message.isObject()) {
                throw new BusinessException(422, "消息必须是对象");
            }
            String messageId = message.path("id").asText("");
            if (messageId.isEmpty()) {
                messageId = UUID.randomUUID().toString();
            }
            if (messageId.length() > 128) {
                throw new BusinessException(400, "消息标识过长");
            }
            if (ids.add(messageId)) {
                messages.insert(id, messageId, ++position, json.write(message));
            }
        }
        touch(id);
        return Map.of("status", "ok", "message_count", ids.size());
    }

    @Override
    public List<JsonNode> turns(String id, ClientIdentity actor) {
        if (access.visible(id, actor) == null) {
            return List.of();
        }
        Map<String, String> jobs = new HashMap<>();
        for (AgentTurnMapper.JobStatus row : turns.jobStatuses(id)) {
            jobs.put(row.getRequestId(), row.getStatus());
        }
        return turns.listJson(id).stream().map(json::read)
                .filter(row -> row.isObject() && row.path("request_id").isTextual()
                        && !row.path("request_id").asText().isEmpty())
                .map(row -> reconcileTurn((ObjectNode) row, jobs)).toList();
    }

    @Override
    @Transactional
    public Map<String, Object> replaceTurns(String id, ClientIdentity actor, JsonNode body) {
        AccessControl.requireEditor(actor);
        if (!body.isObject() && !body.isArray()) {
            throw new BusinessException(422, "轮次快照必须是对象或数组");
        }
        User user = activity.lockActive(actor.userId());
        access.ensure(id, user.getId());
        JsonNode incoming = body.isObject() ? body.path("turns") : body;
        Map<String, ObjectNode> merged = new LinkedHashMap<>();
        for (String stored : turns.listJson(id)) {
            JsonNode row = json.read(stored);
            if (row.isObject() && row.path("request_id").isTextual() && !row.path("request_id").asText().isEmpty()) {
                merged.put(row.path("request_id").asText(), (ObjectNode) row);
            }
        }
        if (incoming.isArray()) {
            for (int index = Math.max(0, incoming.size() - MAX_TURNS); index < incoming.size(); index++) {
                mergeTurn(merged, incoming.get(index));
            }
        }
        List<ObjectNode> rows = new ArrayList<>(merged.values());
        rows.sort(Comparator.comparingDouble(row -> row.path("started_at").isNumber()
                ? row.path("started_at").doubleValue() : 0));
        turns.deleteBySession(id);
        int start = Math.max(0, rows.size() - MAX_TURNS);
        for (int index = start; index < rows.size(); index++) {
            ObjectNode row = rows.get(index);
            turns.insert(id, row.path("request_id").asText(), index - start, json.write(row));
        }
        touch(id);
        return Map.of("status", "ok", "turn_count", rows.size() - start);
    }

    private void mergeTurn(Map<String, ObjectNode> merged, JsonNode incoming) {
        JsonNode id = incoming.path("request_id");
        if (!incoming.isObject() || !id.isTextual() || id.asText().isEmpty()) {
            return;
        }
        String requestId = id.asText();
        if (requestId.length() > 128) {
            throw new BusinessException(400, "执行轮次标识过长");
        }
        ObjectNode row = merged.computeIfAbsent(requestId, key -> json.object());
        if (Set.of("completed", "done", "error", "stopped").contains(row.path("status").asText())
                && Set.of("running", "waiting_review").contains(incoming.path("status").asText())) {
            return;
        }
        row.setAll((ObjectNode) incoming);
    }

    private JsonNode reconcileTurn(ObjectNode row, Map<String, String> jobs) {
        if (!"running".equals(row.path("status").asText())) {
            return row;
        }
        String status = jobs.getOrDefault(row.path("request_id").asText(), "");
        if ("running".equals(status) || "waiting_review".equals(status)) {
            return row;
        }
        row.put("status", switch (status) {
            case "completed" -> "done";
            case "stopped" -> "stopped";
            default -> "error";
        });
        if (row.path("completed_at").asLong() == 0) {
            row.put("completed_at", System.currentTimeMillis());
        }
        row.put("thinking_status", "completed".equals(status) ? "completed" : "error");
        if (status.isEmpty()) {
            row.put("interruption_reason", "未找到可恢复的生成任务");
        }
        return row;
    }

    private void touch(String id) {
        update(Wrappers.<ConversationSession>lambdaUpdate().eq(ConversationSession::getSessionId, id)
                .set(ConversationSession::getUpdatedAt, System.currentTimeMillis()));
    }

    private SessionSummaryVO summary(SessionMapper.Summary row) {
        JsonNode metadata = json.read(row.getMetadataJson());
        String name = metadata.path("name").asText("").strip();
        boolean saved = row.getFilename() != null;
        if (DEFAULT_NAMES.contains(name)) {
            String title = saved ? row.getBlueprintName() : name;
            name = compactTitle(title == null ? "" : title);
        }
        JsonNode blueprintMeta = row.getBlueprintMeta() == null || row.getBlueprintMeta().isBlank()
                ? null : json.read(row.getBlueprintMeta());
        return new SessionSummaryVO(row.getSessionId(),
                saved ? row.getFilename() : metadata.path("filename").asText(null),
                name, metadata.path("building_type").asText(null),
                metaText(blueprintMeta, "author"), metaText(blueprintMeta, "style"), metaText(blueprintMeta, "type"),
                row.getCategoryId(), row.getCreatedAt(),
                row.getUpdatedAt(), saved ? row.getElementsCount() : 0, saved ? row.getComponentsCount() : 0,
                saved ? "saved" : "draft", Boolean.TRUE.equals(row.getLocked()), row.getMessageCount(), row.getTurnCount());
    }

    private static String metaText(JsonNode meta, String field) {
        JsonNode value = meta == null ? null : meta.get(field);
        return value != null && value.isTextual() ? cleanMetaText(value.textValue()) : null;
    }

    private static String cleanMetaText(String value) {
        if (value == null) {
            return null;
        }
        String stripped = value.strip();
        return stripped.isEmpty() ? null : stripped;
    }

    private static String compactTitle(String title) {
        String normalized = title.replaceAll("(?U)\\s+", "");
        if (normalized.isEmpty()) {
            return "未命名建筑";
        }
        String first = Arrays.stream(normalized.split("[：:，,；;。]"))
                .filter(value -> !value.isEmpty()).findFirst().orElse(normalized);
        return first.codePointCount(0, first.length()) > 16 ? first.substring(0, first.offsetByCodePoints(0, 16)) + "…" : first;
    }
}
