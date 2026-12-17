package com.zzzlew.server.impl;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.spring.service.impl.ServiceImpl;
import com.fasterxml.jackson.databind.JsonNode;
import com.zzzlew.domain.entity.AuditLog;
import com.zzzlew.domain.entity.User;
import com.zzzlew.domain.vo.PageVO;
import com.zzzlew.exception.BusinessException;
import com.zzzlew.mapper.AuditLogMapper;
import com.zzzlew.mapper.UserMapper;
import com.zzzlew.security.AccessControl;
import com.zzzlew.security.ClientIdentity;
import com.zzzlew.security.TokenSessionService;
import com.zzzlew.server.AccountActivityService;
import com.zzzlew.server.AdminService;
import com.zzzlew.server.UserService;
import com.zzzlew.utils.JsonData;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Duration;
import java.util.*;

@Service
@RequiredArgsConstructor
public class AdminServiceImpl extends ServiceImpl<AuditLogMapper, AuditLog> implements AdminService {
    private static final Set<String> EDITABLE = Set.of("identity", "status", "operations_remaining", "ai_remaining",
            "operations_daily_limit", "ai_daily_limit");

    private final UserMapper users;
    private final UserService userService;
    private final AccountActivityService activity;
    private final TokenSessionService tokens;
    private final JsonData json;

    @Override
    public Map<String, Object> statistics(ClientIdentity actor) {
        AccessControl.requireAdmin(actor);
        long now = System.currentTimeMillis();
        return baseMapper.statistics(now - Duration.ofDays(7).toMillis(), now - Duration.ofDays(1).toMillis());
    }

    @Override
    public PageVO<Map<String, Object>> users(ClientIdentity actor, String query, String status, int page, int pageSize) {
        AccessControl.requireAdmin(actor);
        if (status != null && !Set.of("active", "blocked").contains(status)) {
            throw new BusinessException(422, "用户状态无效");
        }
        List<Map<String, Object>> items = users.adminPage(query, status, (page - 1L) * pageSize, pageSize)
                .stream().map(this::userView).toList();
        return new PageVO<>(items, users.adminCount(query, status), page, pageSize);
    }

    @Override
    @Transactional
    public Map<String, Object> updateUser(ClientIdentity actor, String id, JsonNode input) {
        User row = changeUser(actor, id, input, false);
        return userView(row);
    }

    @Override
    @Transactional
    public Map<String, String> deleteUser(ClientIdentity actor, String id) {
        changeUser(actor, id, json.object().put("status", "deleted"), true);
        return Map.of("status", "deleted", "user_id", id);
    }

    private User changeUser(ClientIdentity actor, String id, JsonNode input, boolean deleted) {
        AccessControl.requireAdmin(actor);
        if (!input.isObject() || input.isEmpty()) {
            throw new BusinessException(400, "请提供需要修改的字段");
        }
        input.fields().forEachRemaining(field -> {
            if (!EDITABLE.contains(field.getKey()) || field.getValue().isNull()) {
                throw new BusinessException(422, "管理字段无效：" + field.getKey());
            }
        });
        List<String> adminIds = users.lockActiveAdmins();
        User admin = activity.lockActive(actor.userId());
        AccessControl.requireAdmin(admin);
        User user = users.lockById(id);
        if (user == null || "deleted".equals(user.getStatus())) {
            throw new BusinessException(404, "用户不存在");
        }

        int identity = number(input, "identity", user.getIdentity(), 1, 2);
        String status = input.path("status").asText(user.getStatus());
        if (!deleted && !Set.of("active", "blocked").contains(status)) {
            throw new BusinessException(422, "用户状态无效");
        }
        if (identity != 2 || !"active".equals(status)) {
            if (id.equals(admin.getId())) {
                throw new BusinessException(409, "不能停用、删除或降级当前登录的管理员");
            }
            if (adminIds.size() <= 1 && adminIds.contains(id)) {
                throw new BusinessException(409, "至少需要保留一个有效管理员");
            }
        }

        activity.refreshQuota(user);
        int currentOperationLimit = user.getOperationsDailyLimit();
        int currentAiLimit = user.getAiDailyLimit();
        int operationLimit = number(input, "operations_daily_limit", currentOperationLimit, 0, 1_000_000_000);
        int aiLimit = number(input, "ai_daily_limit", currentAiLimit, 0, 1_000_000_000);
        int operationsLeft = user.getOperationsRemaining();
        int aiLeft = user.getAiRemaining();
        if (input.has("operations_daily_limit")) {
            operationsLeft = Math.max(0, operationLimit - Math.max(0, currentOperationLimit - operationsLeft));
        }
        if (input.has("ai_daily_limit")) {
            aiLeft = Math.max(0, aiLimit - Math.max(0, currentAiLimit - aiLeft));
        }
        operationsLeft = number(input, "operations_remaining", operationsLeft, 0, 1_000_000_000);
        aiLeft = number(input, "ai_remaining", aiLeft, 0, 1_000_000_000);
        Map<String, Object> before = userView(user);
        boolean authChanged = identity != user.getIdentity() || !status.equals(user.getStatus());
        LambdaUpdateWrapper<User> update = Wrappers.<User>lambdaUpdate().eq(User::getId, id)
                .set(User::getIdentity, identity).set(User::getStatus, status)
                .set(User::getOperationsDailyLimit, operationLimit).set(User::getAiDailyLimit, aiLimit)
                .set(User::getOperationsRemaining, operationsLeft).set(User::getAiRemaining, aiLeft);
        userService.update(update);
        user.setIdentity(identity);
        user.setStatus(status);
        user.setOperationsDailyLimit(operationLimit);
        user.setAiDailyLimit(aiLimit);
        user.setOperationsRemaining(operationsLeft);
        user.setAiRemaining(aiLeft);
        Map<String, Object> after = userView(user);
        Map<String, Object> previousFields = new LinkedHashMap<>();
        Map<String, Object> updatedFields = new LinkedHashMap<>();
        for (String key : EDITABLE) {
            if (!Objects.equals(before.get(key), after.get(key))) {
                previousFields.put(key, before.get(key));
                updatedFields.put(key, after.get(key));
            }
        }
        activity.audit(admin, deleted ? "user.delete" : "user.update", id, null,
                Map.of("username", user.getUsername(), "before", previousFields, "after", updatedFields));
        if (authChanged) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    tokens.notifyAccountChange(id);
                }
            });
        }
        return user;
    }

    @Override
    public PageVO<Map<String, Object>> logs(ClientIdentity actor, String userId, String action, String query,
                                            Long since, Long until, boolean details, int page, int pageSize) {
        AccessControl.requireAdmin(actor);
        AuditLogMapper.Filter filter = new AuditLogMapper.Filter(userId, action, query, since, until, details,
                (page - 1L) * pageSize, pageSize);
        return new PageVO<>(baseMapper.page(filter).stream().map(this::logView).toList(),
                baseMapper.count(filter), page, pageSize);
    }

    @Override
    public Map<String, Object> log(ClientIdentity actor, String id) {
        AccessControl.requireAdmin(actor);
        AuditLog row = getById(id);
        if (row == null) {
            throw new BusinessException(404, "找不到对应的操作记录");
        }
        return logView(row);
    }

    @Override
    @Transactional
    public int deleteLogs(ClientIdentity actor, String id) {
        AccessControl.requireAdmin(actor);
        AccessControl.requireAdmin(activity.lockActive(actor.userId()));
        if (id == null) {
            return baseMapper.delete(Wrappers.emptyWrapper());
        }
        if (!removeById(id)) {
            throw new BusinessException(404, "找不到对应的操作记录");
        }
        return 1;
    }

    private Map<String, Object> userView(User row) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", row.getId());
        result.put("username", row.getUsername());
        result.put("email", row.getEmail());
        result.put("identity", row.getIdentity());
        result.put("status", row.getStatus());
        result.put("created_at", row.getCreatedAt());
        result.put("operations_daily_limit", row.getOperationsDailyLimit());
        result.put("ai_daily_limit", row.getAiDailyLimit());
        result.put("operations_remaining", row.getOperationsRemaining());
        result.put("ai_remaining", row.getAiRemaining());
        result.put("operations_used", row.getOperationsUsed());
        result.put("ai_used", row.getAiUsed());
        result.put("usage_reset_at", row.getUsageResetAt());
        result.put("is_admin", row.getIdentity() == 2);
        Map<String, Object> usage = activity.usage(row);
        result.put("usage", usage);
        if (row.getIdentity() != 2) {
            result.put("operations_remaining", ((Map<?, ?>) usage.get("operations")).get("remaining"));
            result.put("ai_remaining", ((Map<?, ?>) usage.get("ai")).get("remaining"));
        }
        return result;
    }

    private Map<String, Object> logView(AuditLog row) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", row.getId());
        result.put("actor_id", row.getActorId());
        result.put("actor_name", row.getActorName());
        result.put("action", row.getAction());
        result.put("resource", row.getResource());
        result.put("session_id", row.getSessionId());
        result.put("request_id", row.getRequestId());
        result.put("created_at", row.getCreatedAt());
        if (row.getDetails() != null) {
            result.put("details", json.read(row.getDetails()));
        }
        return result;
    }

    private static int number(JsonNode input, String key, int fallback, int min, int max) {
        JsonNode value = input.get(key);
        if (value == null) {
            return fallback;
        }
        if (!value.isIntegralNumber() || !value.canConvertToInt() || value.intValue() < min || value.intValue() > max) {
            throw new BusinessException(422, "数值无效：" + key);
        }
        return value.intValue();
    }
}
