package com.zzzlew.utils;

import com.zzzlew.exception.BusinessException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

@Slf4j
@Component
public class RedisState {
    private static final DefaultRedisScript<Long> INCREMENT = new DefaultRedisScript<>("""
            local count = redis.call('INCR', KEYS[1])
            if count == 1 then redis.call('EXPIRE', KEYS[1], ARGV[1]) end
            return count
            """, Long.class);
    private static final DefaultRedisScript<Long> RELEASE = new DefaultRedisScript<>("""
            if redis.call('GET', KEYS[1]) == ARGV[1] then return redis.call('DEL', KEYS[1]) end
            return 0
            """, Long.class);

    private final StringRedisTemplate redis;
    private final String prefix;

    public RedisState(StringRedisTemplate redis, @Value("${wild.redis.key-prefix:wild:}") String prefix) {
        this.redis = redis;
        this.prefix = prefix;
    }

    public String key(String suffix) {
        return prefix + suffix;
    }

    public void limit(String suffix, int maximum, int seconds) {
        Long count = redis.execute(INCREMENT, List.of(key(suffix)), Integer.toString(seconds));
        if (count != null && count > maximum) {
            throw new BusinessException(429, "操作过于频繁，请稍后重试");
        }
    }

    public boolean isLeased(String suffix) {
        return Boolean.TRUE.equals(redis.hasKey(key(suffix)));
    }

    public Lease tryLease(String suffix, Duration duration, int status, String message) {
        String key = key(suffix);
        String owner = UUID.randomUUID().toString();
        if (!Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(key, owner, duration))) {
            throw new BusinessException(status, message);
        }
        return () -> {
            try {
                redis.execute(RELEASE, List.of(key), owner);
            } catch (DataAccessException error) {
                log.warn("Redis 互斥租约释放失败，等待租约到期");
            }
        };
    }

    @FunctionalInterface
    public interface Lease extends AutoCloseable {
        @Override
        void close();
    }
}
