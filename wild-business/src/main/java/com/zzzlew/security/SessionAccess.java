package com.zzzlew.security;

import com.zzzlew.domain.entity.ConversationSession;
import com.zzzlew.domain.entity.OperationReceipt;
import com.zzzlew.exception.BusinessException;
import com.zzzlew.mapper.BlueprintMapper;
import com.zzzlew.mapper.OperationReceiptMapper;
import com.zzzlew.utils.JsonData;
import com.zzzlew.mapper.SessionMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.regex.Pattern;

@Component
@RequiredArgsConstructor
public class SessionAccess {
    private static final Pattern SESSION_ID = Pattern.compile("[A-Za-z0-9_-]{1,128}");

    private final SessionMapper sessions;
    private final BlueprintMapper blueprints;
    private final OperationReceiptMapper receipts;

    public void validate(String id) {
        if (id == null || !SESSION_ID.matcher(id).matches()) {
            throw new BusinessException(400, "无效的 session_id");
        }
    }

    public ConversationSession visible(String id, ClientIdentity actor) {
        validate(id);
        ConversationSession row = sessions.selectById(id);
        if (row != null) {
            AccessControl.checkVisible(row.getOwnerId(), actor);
        }
        return row;
    }

    // 调用方在同一事务中持有会话行锁。
    public void requireUnlocked(String id) {
        if (id != null && blueprints.lockedFilename(id) != null) {
            throw new BusinessException(423, "蓝图已锁定，请管理员解锁后再修改");
        }
    }

    // 删除凭证仅保存会话 ID，防止迟到的历史同步或 Agent 请求重新创建已删除的会话。
    public void markDeleted(String id) {
        OperationReceipt receipt = new OperationReceipt();
        receipt.setId(deletionReceiptId(id));
        receipt.setResource("session.delete");
        receipt.setSessionId(id);
        receipts.insertIfAbsent(receipt);
    }

    private static String deletionReceiptId(String id) {
        return JsonData.sha256("session.delete:" + id);
    }

    public ConversationSession ensure(String id, String ownerId) {
        validate(id);
        ConversationSession row = sessions.lockById(id);
        if (row != null) {
            return row;
        }
        if (receipts.selectById(deletionReceiptId(id)) != null) {
            throw new BusinessException(410, "会话已删除，请新建会话");
        }
        long now = System.currentTimeMillis();
        row = new ConversationSession();
        row.setSessionId(id);
        row.setOwnerId(ownerId);
        row.setMetadataJson("{\"name\":\"新建筑\"}");
        row.setCreatedAt(now);
        row.setUpdatedAt(now);
        sessions.ensure(row);
        return sessions.lockById(id);
    }
}
