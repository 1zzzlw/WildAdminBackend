package com.zzzlew.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.zzzlew.domain.entity.User;
import com.zzzlew.mapper.UserMapper;
import com.zzzlew.utils.JsonData;
import com.zzzlew.utils.RedisState;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;

@Slf4j
@Service
public class TokenSessionService {
    public static final String COOKIE = "wild_session";
    public static final String REVOCATION_TOPIC = "business:revocation";
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final DefaultRedisScript<Long> ROTATE = new DefaultRedisScript<>("""
            redis.call('SET', KEYS[1], ARGV[1], 'EX', ARGV[2])
            return redis.call('DEL', KEYS[2])
            """, Long.class);

    private final StringRedisTemplate redis;
    private final RedisState state;
    private final UserMapper users;
    private final JsonData json;
    private final Duration ttl;

    public TokenSessionService(StringRedisTemplate redis, RedisState state, UserMapper users, JsonData json,
                               @Value("${wild.redis.session-seconds:43200}") long ttlSeconds) {
        this.redis = redis;
        this.state = state;
        this.users = users;
        this.json = json;
        this.ttl = Duration.ofSeconds(ttlSeconds);
    }

    public Duration ttl() {
        return ttl;
    }

    public String issue(String userId, String previous, String passwordVersion) {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        String digest = JsonData.sha256(token);
        Map<String, String> data = userId == null ? Map.of("username", "游客", "role", "guest")
                : Map.of("id", userId, "passwordVersion", passwordVersion);
        String oldDigest = digest(previous);
        if (oldDigest == null) {
            redis.opsForValue().set(sessionKey(digest), json.write(data), ttl);
        } else {
            redis.execute(ROTATE, List.of(sessionKey(digest), sessionKey(oldDigest)), json.write(data),
                    Long.toString(ttl.toSeconds()));
            publish("token:" + oldDigest);
        }
        return token;
    }

    public ClientIdentity resolve(String token) {
        return resolveDigest(digest(token));
    }

    public ClientIdentity resolveDigest(String digest) {
        if (digest == null) {
            return ClientIdentity.ANONYMOUS;
        }
        String value = redis.opsForValue().get(sessionKey(digest));
        if (value == null) {
            return ClientIdentity.ANONYMOUS;
        }
        JsonNode data = json.read(value);
        if ("guest".equals(data.path("role").asText())) {
            return new ClientIdentity(null, true, digest);
        }
        String id = data.path("id").asText(null);
        User user = id == null ? null : users.selectById(id);
        if (user == null || !"active".equals(user.getStatus())) return ClientIdentity.ANONYMOUS;
        String version = data.path("passwordVersion").asText(null);
        // 历史会话在重置密码后失效，新会话直接与登录时的凭据版本绑定。
        boolean valid = version == null
                ? !Boolean.TRUE.equals(redis.hasKey(legacyRevocationKey(id)))
                : version.equals(passwordVersion(user));
        return valid ? new ClientIdentity(user, false, digest) : ClientIdentity.ANONYMOUS;
    }

    public void revoke(String token) {
        String digest = digest(token);
        if (digest != null) {
            redis.delete(sessionKey(digest));
            publish("token:" + digest);
        }
    }

    public static String passwordVersion(User user) {
        return JsonData.sha256(user.getPasswordHash());
    }

    public void revokeLegacyAccountSessions(String userId) {
        redis.opsForValue().set(legacyRevocationKey(userId), "1", ttl);
    }

    private String legacyRevocationKey(String userId) {
        return state.key("auth:legacy-revoked:" + userId);
    }

    public void notifyAccountChange(String userId) {
        publish("user:" + userId);
    }

    private void publish(String value) {
        try {
            redis.convertAndSend(state.key(REVOCATION_TOPIC), value);
        } catch (DataAccessException error) {
            log.warn("登录状态通知发布失败，后续请求仍会重新校验会话");
        }
    }

    private String sessionKey(String digest) {
        return state.key("auth:session:" + digest);
    }

    private static String digest(String token) {
        return token == null || token.isBlank() || token.length() > 128 ? null : JsonData.sha256(token);
    }
}
