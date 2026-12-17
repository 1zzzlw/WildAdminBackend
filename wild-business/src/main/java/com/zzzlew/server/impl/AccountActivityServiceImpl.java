package com.zzzlew.server.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.zzzlew.domain.entity.AuditLog;
import com.zzzlew.domain.entity.OperationReceipt;
import com.zzzlew.domain.entity.User;
import com.zzzlew.exception.BusinessException;
import com.zzzlew.mapper.AuditLogMapper;
import com.zzzlew.mapper.OperationReceiptMapper;
import com.zzzlew.mapper.UserMapper;
import com.zzzlew.server.AccountActivityService;
import com.zzzlew.utils.JsonData;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class AccountActivityServiceImpl implements AccountActivityService {
    private static final ZoneId BEIJING = ZoneId.of("Asia/Shanghai");

    private final UserMapper users;
    private final AuditLogMapper logs;
    private final OperationReceiptMapper receipts;
    private final JsonData json;

    public User lockActive(String userId) {
        User row = users.lockById(userId);
        if (row == null || !"active".equals(row.getStatus())) {
            throw new BusinessException(403, "账号不可用");
        }
        return row;
    }

    public Map<String, Object> usage(User user) {
        boolean unlimited = user.getIdentity() == 2;
        boolean expired = user.getUsageResetAt() <= System.currentTimeMillis();
        long reset = expired ? nextReset() : user.getUsageResetAt();
        return Map.of(
                "operations", quota(user.getOperationsDailyLimit(), user.getOperationsRemaining(),
                        user.getOperationsUsed(), unlimited, expired, reset),
                "ai", quota(user.getAiDailyLimit(), user.getAiRemaining(), user.getAiUsed(), unlimited, expired, reset)
        );
    }

    private Map<String, Object> quota(int limit, int remaining, int used, boolean unlimited, boolean expired, long reset) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("remaining", unlimited ? null : expired ? limit : remaining);
        result.put("used", used);
        result.put("daily_limit", unlimited ? null : limit);
        result.put("resets_at", reset);
        return result;
    }

    public void refreshQuota(User row) {
        if (row.getUsageResetAt() <= System.currentTimeMillis()) {
            row.setOperationsRemaining(row.getOperationsDailyLimit());
            row.setAiRemaining(row.getAiDailyLimit());
            row.setUsageResetAt(nextReset());
            users.update(null, Wrappers.<User>lambdaUpdate().eq(User::getId, row.getId())
                    .set(User::getOperationsRemaining, row.getOperationsRemaining())
                    .set(User::getAiRemaining, row.getAiRemaining())
                    .set(User::getUsageResetAt, row.getUsageResetAt()));
        }
    }

    public void chargeOperation(User row) {
        refreshQuota(row);
        if (row.getIdentity() != 2) {
            if (row.getOperationsRemaining() <= 0) {
                throw new BusinessException(429, "今日手动操作次数已用完，明日零点（北京时间）恢复");
            }
            row.setOperationsRemaining(row.getOperationsRemaining() - 1);
        }
        row.setOperationsUsed(row.getOperationsUsed() + 1);
        users.update(null, Wrappers.<User>lambdaUpdate().eq(User::getId, row.getId())
                .set(User::getOperationsUsed, row.getOperationsUsed())
                .set(User::getOperationsRemaining, row.getOperationsRemaining()));
    }

    public OperationReceipt receipt(User actor, String key) {
        return receipts.selectById(eventId(actor, key));
    }

    public void audit(User actor, String action, String resource, String sessionId, Map<String, ?> details) {
        audit(actor, action, resource, sessionId, details, null);
    }

    public void audit(User actor, String action, String resource, String sessionId, Map<String, ?> details,
                      String operationKey) {
        String safeResource = resource == null ? "" : resource.substring(0, Math.min(resource.length(), 255));
        AuditLog log = new AuditLog();
        log.setId(eventId(actor, operationKey == null ? UUID.randomUUID().toString() : operationKey));
        log.setActorId(actor.getId());
        log.setActorName(actor.getUsername());
        log.setAction(action);
        log.setResource(safeResource);
        log.setSessionId(sessionId);
        log.setDetails(json.write(details));
        log.setCreatedAt(System.currentTimeMillis());
        if (operationKey != null) {
            OperationReceipt receipt = new OperationReceipt();
            receipt.setId(log.getId());
            receipt.setResource(safeResource);
            receipt.setSessionId(sessionId);
            receipt.setFingerprint((String) details.get("fingerprint"));
            receipts.insert(receipt);
        }
        logs.insert(log);
    }

    private static String eventId(User actor, String key) {
        return JsonData.sha256(actor.getId() + ":" + key);
    }

    public long nextReset() {
        return LocalDate.now(BEIJING).plusDays(1).atStartOfDay(BEIJING).toInstant().toEpochMilli();
    }
}
