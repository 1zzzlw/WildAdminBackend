package com.zzzlew.security;

import com.zzzlew.domain.entity.ConversationSession;
import com.zzzlew.exception.BusinessException;
import com.zzzlew.mapper.BlueprintMapper;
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

    public ConversationSession ensure(String id, String ownerId) {
        validate(id);
        ConversationSession row = sessions.lockById(id);
        if (row != null) {
            return row;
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
