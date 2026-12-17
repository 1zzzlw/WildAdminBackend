package com.zzzlew.controller;

import com.zzzlew.storage.BusinessStorage;
import com.zzzlew.websocket.NettyWebSocketServer;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequiredArgsConstructor
public class HealthController {
    private final JdbcTemplate jdbc;
    private final RedisConnectionFactory redis;
    private final BusinessStorage storage;
    private final NettyWebSocketServer sockets;

    @GetMapping("/health/ready")
    public ResponseEntity<Map<String, Object>> ready() {
        boolean mysql = mysqlReady();
        boolean cache = redisReady();
        boolean files = storage.ready();
        boolean websocket = sockets.isRunning();
        boolean ready = mysql && cache && files && websocket;
        return ResponseEntity.status(ready ? 200 : 503).body(Map.of(
                "ready", ready, "mysql", mysql, "redis", cache, "storage", files, "websocket", websocket));
    }

    private boolean mysqlReady() {
        try {
            jdbc.queryForObject("SELECT COUNT(*) FROM (SELECT id FROM users LIMIT 1) AS sample", Long.class);
            return true;
        } catch (DataAccessException error) {
            return false;
        }
    }

    private boolean redisReady() {
        try (RedisConnection connection = redis.getConnection()) {
            return "PONG".equals(connection.ping());
        } catch (DataAccessException error) {
            return false;
        }
    }
}
