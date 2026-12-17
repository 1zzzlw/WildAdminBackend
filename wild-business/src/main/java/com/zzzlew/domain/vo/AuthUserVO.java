package com.zzzlew.domain.vo;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.Map;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record AuthUserVO(String id, String username, String email, Integer identity, String role,
                         @JsonProperty("is_admin") Boolean admin, Map<String, Object> usage) {
    public static AuthUserVO guest() {
        return new AuthUserVO(null, "游客", null, null, "guest", null, null);
    }
}
