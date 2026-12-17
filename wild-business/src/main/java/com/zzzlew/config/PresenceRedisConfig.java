package com.zzzlew.config;

import com.zzzlew.security.TokenSessionService;
import com.zzzlew.server.PresenceService;
import com.zzzlew.utils.RedisState;
import com.zzzlew.websocket.NettyWebSocketServer;
import com.zzzlew.websocket.WebSocketConnectionRegistry;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

import java.nio.charset.StandardCharsets;

@Configuration
public class PresenceRedisConfig {
    @Bean
    public RedisMessageListenerContainer websocketRedisListeners(RedisConnectionFactory factory, RedisState state,
                                                                  NettyWebSocketServer server,
                                                                  WebSocketConnectionRegistry registry) {
        RedisMessageListenerContainer container = new RedisMessageListenerContainer();
        container.setConnectionFactory(factory);
        container.addMessageListener((message, pattern) -> server.refreshPresence(),
                new ChannelTopic(state.key(PresenceService.CHANGE_TOPIC)));
        container.addMessageListener((message, pattern) -> registry.revoke(new String(message.getBody(), StandardCharsets.UTF_8)),
                new ChannelTopic(state.key(TokenSessionService.REVOCATION_TOPIC)));
        return container;
    }
}
