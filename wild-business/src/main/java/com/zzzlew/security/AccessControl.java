package com.zzzlew.security;

import com.zzzlew.domain.entity.User;
import com.zzzlew.exception.BusinessException;

public final class AccessControl {
    private AccessControl() {
    }

    public static void requireEditor(ClientIdentity actor) {
        if (!actor.editor()) {
            throw new BusinessException(actor.guest() ? 403 : 401, "请使用账号密码登录后操作");
        }
    }

    public static void requireAdmin(ClientIdentity actor) {
        requireEditor(actor);
        requireAdmin(actor.user());
    }

    public static void requireAdmin(User user) {
        if (user.getIdentity() != 2) {
            throw new BusinessException(403, "此操作需要管理员权限");
        }
    }

    public static void checkVisible(String ownerId, ClientIdentity actor) {
        if (ownerId != null && !actor.editor()) {
            throw new BusinessException(404, "资料不存在");
        }
    }
}
