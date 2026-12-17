package com.zzzlew.security;

import com.zzzlew.domain.entity.User;

public record ClientIdentity(User user, boolean guest, String tokenDigest) {
    public static final ClientIdentity ANONYMOUS = new ClientIdentity(null, false, null);

    public boolean editor() {
        return user != null;
    }

    public boolean admin() {
        return editor() && user.getIdentity() == 2;
    }

    public String userId() {
        return editor() ? user.getId() : null;
    }
}
