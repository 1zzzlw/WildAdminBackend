package com.zzzlew.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

@Component
public class WebOrigin {
    private final Set<String> trusted;

    public WebOrigin(@Value("${wild.web.allowed-origins:}") String origins) {
        trusted = Arrays.stream(origins.split(",")).map(String::strip).filter(value -> !value.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
    }

    public boolean allows(String origin, String host) {
        // CLI 或同源的非浏览器客户端可以没有 Origin。
        if (origin == null || trusted.contains(origin)) {
            return true;
        }
        try {
            URI uri = URI.create(origin);
            return ("http".equals(uri.getScheme()) || "https".equals(uri.getScheme()))
                    && uri.getHost() != null && uri.getUserInfo() == null
                    && uri.getAuthority().equalsIgnoreCase(host);
        } catch (IllegalArgumentException error) {
            return false;
        }
    }
}
