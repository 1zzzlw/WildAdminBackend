package com.zzzlew.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("wild.websocket")
public record WebSocketProperties(
        @DefaultValue("0.0.0.0") String host,
        @DefaultValue("7001") int port,
        @DefaultValue("true") boolean presenceEnabled,
        @DefaultValue("127.0.0.0/8,::1/128") String trustedProxies
) {
}
