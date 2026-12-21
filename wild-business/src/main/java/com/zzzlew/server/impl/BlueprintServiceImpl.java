package com.zzzlew.server.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.spring.service.impl.ServiceImpl;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.zzzlew.domain.blueprint.BlueprintChanges;
import com.zzzlew.domain.blueprint.BlueprintMetrics;
import com.zzzlew.domain.entity.Blueprint;
import com.zzzlew.domain.entity.ConversationSession;
import com.zzzlew.domain.entity.OperationReceipt;
import com.zzzlew.domain.entity.User;
import com.zzzlew.domain.vo.BlueprintSummaryVO;
import com.zzzlew.domain.vo.PageVO;
import com.zzzlew.exception.BusinessException;
import com.zzzlew.mapper.BlueprintMapper;
import com.zzzlew.mapper.BuildingCategoryMapper;
import com.zzzlew.mapper.SessionMapper;
import com.zzzlew.security.AccessControl;
import com.zzzlew.security.ClientIdentity;
import com.zzzlew.security.SessionAccess;
import com.zzzlew.server.AccountActivityService;
import com.zzzlew.server.BlueprintService;
import com.zzzlew.utils.JsonData;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
@RequiredArgsConstructor
public class BlueprintServiceImpl extends ServiceImpl<BlueprintMapper, Blueprint> implements BlueprintService {
    private static final Pattern FILENAME = Pattern.compile("(?:[0-9]{4}-[0-9]{2}-[0-9]{2}/)?[^/]+\\.wild");
    private static final Pattern SESSION_PREFIX = Pattern.compile("^(session_[A-Za-z0-9-]+)(?:_|\\.)");
    // 行版本用于当前进程内的重验证，服务重启时分配新的 ETag 命名空间。
    private static final String ETAG_NAMESPACE = UUID.randomUUID().toString();

    private final SessionMapper sessions;
    private final BuildingCategoryMapper categories;
    private final SessionAccess sessionAccess;
    private final AccountActivityService activity;
    private final JsonData json;

    @Override
    public List<BlueprintSummaryVO> scenes(ClientIdentity actor) {
        return baseMapper.listSummaries(!actor.editor()).stream().map(BlueprintSummaryVO::from).toList();
    }

    @Override
    public Scene scene(String filename, ClientIdentity actor, List<String> validators) {
        validateFilename(filename);
        BlueprintMapper.SceneContent row = baseMapper.readScene(filename, ETAG_NAMESPACE,
                validators.contains("*"), validators);
        if (row == null) {
            throw new BusinessException(404, "蓝图不存在");
        }
        AccessControl.checkVisible(row.ownerId(), actor);
        if (actor.editor()) {
            activity.audit(actor.user(), "blueprint.view", filename, null, Map.of());
        }
        String blueprintJson = row.blueprintJson();
        return new Scene(row.etag(), blueprintJson == null ? null : blueprintJson.getBytes(StandardCharsets.UTF_8));
    }

    @Override
    @Transactional
    public Map<String, Object> saveScene(String filename, ClientIdentity actor, JsonNode blueprint,
                                         String operationId, String label, Long baseRevision, Integer category) {
        AccessControl.requireEditor(actor);
        validateFilename(filename);
        if (!(blueprint instanceof ObjectNode document) || !blueprint.path("meta").isObject()
                || !blueprint.path("geometry").isObject()) {
            throw new BusinessException(400, "JSON 必须包含 meta 和 geometry 对象");
        }
        User user = activity.lockActive(actor.userId());
        String operationKey = operationId == null ? null : "blueprint.edit:" + operationId;
        ObjectNode payload = category == null ? document
                : json.object().put("category_id", category).set("blueprint", document);
        String fingerprint = json.fingerprint(payload);
        if (operationKey != null) {
            OperationReceipt receipt = activity.receipt(user, operationKey);
            if (receipt != null) {
                if (!filename.equals(receipt.getResource()) || !fingerprint.equals(receipt.getFingerprint())) {
                    throw new BusinessException(409, "操作标识已用于其他内容，请刷新蓝图后重试");
                }
                return saved(filename, user);
            }
        }

        Blueprint existing = getById(filename);
        String sessionId = existing == null ? inferSession(filename) : existing.getSessionId();
        String ownerId = user.getId();
        ConversationSession session = null;
        if (sessionId != null) {
            session = sessionAccess.ensure(sessionId, ownerId);
            sessionAccess.requireUnlocked(sessionId);
        }
        Blueprint current = baseMapper.lockByFilename(filename);
        requireUnlocked(current);
        ObjectNode before = current == null ? json.object() : (ObjectNode) json.read(current.getBlueprintJson());
        boolean changed = !json.fingerprint(BlueprintChanges.content(before)).equals(json.fingerprint(BlueprintChanges.content(document)));
        if (changed && current != null && baseRevision != null
                && before.path("editor").path("revision").asLong(1) != baseRevision) {
            throw new BusinessException(409, "蓝图已被其他操作更新，请重新加载后再修改");
        }
        if (changed) {
            activity.chargeOperation(user);
        }

        Integer categoryId = current == null ? null : current.getCategoryId();
        if (category != null) {
            categoryId = category == 0 ? null : category;
            requireCategory(categoryId);
        } else if (current == null && session != null) {
            Blueprint previous = baseMapper.latest(sessionId);
            categoryId = previous == null ? session.getCategoryId() : previous.getCategoryId();
        }
        if (session != null && session.getCategoryId() != null) {
            sessions.update(null, Wrappers.<ConversationSession>lambdaUpdate()
                    .eq(ConversationSession::getSessionId, sessionId).set(ConversationSession::getCategoryId, null));
        }
        String name = document.path("meta").path("name").asText("");
        if (name.isEmpty()) {
            String basename = filename.substring(filename.lastIndexOf('/') + 1);
            name = basename.substring(0, basename.length() - 5);
        }
        name = abbreviate(name, 255);
        writeBlueprint(filename, current, session, ownerId, categoryId, name, document);

        Map<String, Object> details = new LinkedHashMap<>(BlueprintChanges.describe(before, document));
        details.put("label", label);
        details.put("fingerprint", fingerprint);
        details.put("charged", changed);
        details.put("source", "user");
        activity.audit(user, changed ? "blueprint.edit" : "blueprint.save", filename, sessionId, details, operationKey);
        return saved(filename, user);
    }

    private void writeBlueprint(String filename, Blueprint current, ConversationSession session, String ownerId,
                                Integer category, String name, ObjectNode document) {
        long now = System.currentTimeMillis();
        int elements = document.path("geometry").path("elements").size();
        int components = document.path("geometry").path("components").size();
        String value = json.write(document);
        if (current != null) {
            update(Wrappers.<Blueprint>lambdaUpdate().eq(Blueprint::getFilename, filename)
                    .set(Blueprint::getCategoryId, category).set(Blueprint::getName, name)
                    .set(Blueprint::getElementsCount, elements).set(Blueprint::getComponentsCount, components)
                    .set(Blueprint::getBlueprintJson, value, "jdbcType=OTHER").set(Blueprint::getUpdatedAt, now));
            return;
        }
        Blueprint row = new Blueprint();
        row.setFilename(filename);
        row.setSessionId(session == null ? null : session.getSessionId());
        row.setOwnerId(session == null ? ownerId : session.getOwnerId());
        row.setCategoryId(category);
        row.setName(name);
        row.setElementsCount(elements);
        row.setComponentsCount(components);
        row.setBlueprintJson(value);
        row.setLocked(false);
        row.setCreatedAt(now);
        row.setUpdatedAt(now);
        save(row);
    }

    @Override
    public PageVO<Map<String, Object>> adminPage(ClientIdentity actor, String query, Boolean locked, Integer category,
                                                  int page, int pageSize) {
        AccessControl.requireAdmin(actor);
        BlueprintMapper.Filter filter = new BlueprintMapper.Filter(query, locked, category, (page - 1L) * pageSize, pageSize);
        return new PageVO<>(baseMapper.adminPage(filter), baseMapper.adminCount(filter), page, pageSize);
    }

    @Override
    @Transactional
    public int manage(ClientIdentity actor, List<String> filenames, boolean delete, Integer category) {
        AccessControl.requireAdmin(actor);
        if (filenames.isEmpty() || filenames.size() > 100) {
            throw new BusinessException(422, "请选择 1–100 个蓝图");
        }
        filenames.forEach(BlueprintServiceImpl::validateFilename);
        List<String> names = filenames.stream().distinct().sorted().toList();
        User user = activity.lockActive(actor.userId());
        AccessControl.requireAdmin(user);

        list(Wrappers.<Blueprint>lambdaQuery().select(Blueprint::getFilename, Blueprint::getSessionId)
                .in(Blueprint::getFilename, names)).stream().map(Blueprint::getSessionId).filter(Objects::nonNull)
                .distinct().sorted().forEach(sessions::lockById);
        if (!delete) {
            requireCategory(category);
        }
        List<Blueprint> rows = new ArrayList<>();
        for (String name : names) {
            Blueprint row = baseMapper.lockByFilename(name);
            if (row == null) {
                throw new BusinessException(404, "蓝图不存在：" + name);
            }
            requireUnlocked(row);
            rows.add(row);
        }
        if (delete) {
            removeByIds(names);
        } else {
            update(Wrappers.<Blueprint>lambdaUpdate().in(Blueprint::getFilename, names).set(Blueprint::getCategoryId, category));
        }
        Map<String, Object> details = new LinkedHashMap<>();
        if (!delete) {
            details.put("category_id", category);
        }
        for (Blueprint row : rows) {
            activity.audit(user, delete ? "blueprint.delete" : "blueprint.category",
                    row.getFilename(), row.getSessionId(), details);
        }
        return rows.size();
    }

    @Override
    @Transactional
    public Map<String, Object> setLock(ClientIdentity actor, String filename, boolean locked) {
        AccessControl.requireAdmin(actor);
        validateFilename(filename);
        User user = activity.lockActive(actor.userId());
        AccessControl.requireAdmin(user);
        Blueprint snapshot = getById(filename);
        if (snapshot != null && snapshot.getSessionId() != null) {
            sessions.lockById(snapshot.getSessionId());
        }
        Blueprint row = baseMapper.lockByFilename(filename);
        if (row == null) {
            throw new BusinessException(404, "蓝图不存在");
        }
        boolean before = Boolean.TRUE.equals(row.getLocked());
        if (before != locked) {
            update(Wrappers.<Blueprint>lambdaUpdate().eq(Blueprint::getFilename, filename)
                    .set(Blueprint::getLocked, locked)
                    .set(Blueprint::getLockedBy, locked ? user.getId() : null)
                    .set(Blueprint::getLockedAt, locked ? System.currentTimeMillis() : null));
            activity.audit(user, locked ? "blueprint.lock" : "blueprint.unlock", filename, row.getSessionId(),
                    Map.of("before", before, "locked", locked));
        }
        return Map.of("filename", filename, "locked", locked);
    }

    @Override
    public Map<String, Object> metrics(ClientIdentity actor, String filename) {
        AccessControl.requireAdmin(actor);
        return BlueprintMetrics.calculate(json.read(readVisible(filename, actor).getBlueprintJson()));
    }

    private Blueprint readVisible(String filename, ClientIdentity actor) {
        validateFilename(filename);
        Blueprint row = getById(filename);
        if (row == null) {
            throw new BusinessException(404, "蓝图不存在");
        }
        AccessControl.checkVisible(row.getOwnerId(), actor);
        if (!actor.editor()) {
            String sessionId = row.getSessionId() == null ? inferSession(filename) : row.getSessionId();
            if (sessionId != null) {
                sessionAccess.visible(sessionId, actor);
            }
        }
        return row;
    }

    private Map<String, Object> saved(String filename, User user) {
        return Map.of("status", "ok", "path", filename, "usage", activity.usage(user));
    }

    private void requireCategory(Integer category) {
        if (category != null && categories.lockExisting(category) == null) {
            throw new BusinessException(400, "该建筑标签已不存在，请重新选择");
        }
    }

    private static void requireUnlocked(Blueprint row) {
        if (row != null && Boolean.TRUE.equals(row.getLocked())) {
            throw new BusinessException(423, "蓝图已锁定，请管理员解锁后再修改或删除");
        }
    }

    private static String inferSession(String filename) {
        Matcher match = SESSION_PREFIX.matcher(filename.substring(filename.lastIndexOf('/') + 1));
        return match.find() ? match.group(1) : null;
    }

    private static void validateFilename(String filename) {
        if (filename == null || filename.length() > 255 || filename.contains("..")
                || filename.contains("\\") || filename.indexOf(0) >= 0 || !FILENAME.matcher(filename).matches()) {
            throw new BusinessException(400, "无效的蓝图名称，格式应为 文件名.wild 或 YYYY-MM-DD/文件名.wild");
        }
    }

    private static String abbreviate(String value, int limit) {
        return value.codePointCount(0, value.length()) > limit
                ? value.substring(0, value.offsetByCodePoints(0, limit)) : value;
    }
}
