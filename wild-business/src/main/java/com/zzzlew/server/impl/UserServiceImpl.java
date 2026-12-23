package com.zzzlew.server.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.spring.service.impl.ServiceImpl;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.zzzlew.domain.dto.PasswordResetDTO;
import com.zzzlew.domain.dto.PasswordResetVerifyDTO;
import com.zzzlew.domain.dto.UserLoginDTO;
import com.zzzlew.domain.dto.UserRegisterDTO;
import com.zzzlew.domain.entity.User;
import com.zzzlew.domain.vo.AuthUserVO;
import com.zzzlew.exception.BusinessException;
import com.zzzlew.mapper.UserMapper;
import com.zzzlew.security.ClientIdentity;
import com.zzzlew.security.TokenSessionService;
import com.zzzlew.server.UserService;
import com.zzzlew.server.AccountActivityService;
import com.zzzlew.utils.JsonData;
import com.zzzlew.utils.RedisState;
import com.zzzlew.utils.RegistrationEmail;
import lombok.extern.slf4j.Slf4j;
import org.bouncycastle.crypto.generators.SCrypt;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.mail.MailException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

@Slf4j
@Service
public class UserServiceImpl extends ServiceImpl<UserMapper, User> implements UserService {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final HexFormat HEX = HexFormat.of();
    private static final DefaultRedisScript<Long> KEEP_TTL = new DefaultRedisScript<>(
            "return redis.call('SET', KEYS[1], ARGV[1], 'XX', 'KEEPTTL') and 1 or 0", Long.class);

    private final StringRedisTemplate redis;
    private final RedisState cache;
    private final JsonData json;
    private final AccountActivityService activity;
    private final ObjectProvider<JavaMailSender> mail;
    private final TransactionTemplate transactions;
    private static final DefaultRedisScript<Long> CONSUME = new DefaultRedisScript<>("""
            if redis.call('GET', KEYS[1]) == ARGV[1] then return redis.call('DEL', KEYS[1]) end
            return 0
            """, Long.class);

    private final TaskExecutor mailExecutor;
    private final TokenSessionService tokens;
    private final String from;
    private final String mailHost;
    private final long codeSeconds;
    private final long resendSeconds;

    public UserServiceImpl(StringRedisTemplate redis, RedisState cache, JsonData json,
                           AccountActivityService activity, ObjectProvider<JavaMailSender> mail, TransactionTemplate transactions,
                           @Qualifier("applicationTaskExecutor") TaskExecutor mailExecutor, TokenSessionService tokens,
                           @Value("${wild.mail.from:}") String from, @Value("${spring.mail.host:}") String mailHost,
                           @Value("${wild.mail.code-seconds:600}") long codeSeconds,
                           @Value("${wild.mail.resend-seconds:60}") long resendSeconds) {
        this.redis = redis;
        this.cache = cache;
        this.json = json;
        this.activity = activity;
        this.mail = mail;
        this.transactions = transactions;
        this.mailExecutor = mailExecutor;
        this.tokens = tokens;
        this.from = from;
        this.mailHost = mailHost;
        this.codeSeconds = codeSeconds;
        this.resendSeconds = resendSeconds;
    }

    @Override
    public SignedIn login(UserLoginDTO input, String clientIp) {
        cache.limit("login:" + JsonData.sha256(clientIp), 30, 60);
        User user = find(input.email());
        String encoded = user == null ? "scrypt$" + "00".repeat(16) + "$" + "00".repeat(32) : user.getPasswordHash();
        boolean verified = verify(input.password(), encoded);
        if (user == null || !verified || !"active".equals(user.getStatus())) {
            throw new BusinessException(401, "邮箱或密码错误");
        }
        activity.audit(user, "auth.login", "", null, Map.of());
        return new SignedIn(view(user), TokenSessionService.passwordVersion(user));
    }

    @Override
    public Map<String, Long> sendEmailCode(String email, String clientIp) {
        JavaMailSender sender = mail.getIfAvailable();
        if (sender == null || mailHost.isBlank() || from.isBlank()) {
            throw new BusinessException(503, "邮箱验证服务暂未配置");
        }
        cache.limit("email:ip:" + JsonData.sha256(clientIp.toLowerCase(Locale.ROOT)), 20, 3600);
        if (find(email) != null) {
            throw new BusinessException(409, "邮箱已注册，请直接登录");
        }
        String digest = emailDigest(email);
        String cooldown = cache.key("email:cooldown:" + digest);
        if (!Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(cooldown, "1", Duration.ofSeconds(resendSeconds)))) {
            throw new BusinessException(429, "验证码已发送，请稍后再试");
        }
        String code = String.format(Locale.ROOT, "%06d", RANDOM.nextInt(1_000_000));
        String nonce = randomHex(16);
        String codeKey = cache.key("email:code:" + digest);
        try {
            redis.opsForValue().set(codeKey, json.write(Map.of("nonce", nonce,
                    "digest", JsonData.sha256(nonce + code), "attempts", 0)), Duration.ofSeconds(codeSeconds));
            sender.send(message -> RegistrationEmail.prepare(message, from, email.toLowerCase(Locale.ROOT),
                    code, codeSeconds));
        } catch (MailException error) {
            redis.delete(List.of(codeKey, cooldown));
            throw new BusinessException(503, "验证码发送失败，请稍后重试");
        }
        return Map.of("resend_after", resendSeconds, "expires_in", codeSeconds);
    }

    @Override
    public SignedIn register(UserRegisterDTO input) {
        String name = input.username().strip();
        if (name.length() < 2 || name.chars().anyMatch(character -> character < 32)) {
            throw new BusinessException(422, "用户名至少 2 个字符，且不能包含控制字符");
        }
        if (!input.password().equals(input.confirmPassword())) {
            throw new BusinessException(422, "两次输入的密码不一致");
        }
        String digest = emailDigest(input.email());
        String codeKey = cache.key("email:code:" + digest);
        try (RedisState.Lease ignored = cache.tryLease("email:register:" + digest, Duration.ofSeconds(30),
                429, "正在处理注册，请稍后重试")) {
            verifyCode(codeKey, input.code());
            User user = transactions.execute(status -> {
                User row = new User();
                row.setId(UUID.randomUUID().toString());
                row.setUsername(name);
                row.setEmail(input.email().toLowerCase(Locale.ROOT));
                row.setPasswordHash(hash(input.password()));
                row.setIdentity(1);
                row.setStatus("active");
                row.setCreatedAt(System.currentTimeMillis());
                row.setOperationsDailyLimit(20);
                row.setAiDailyLimit(5);
                row.setOperationsRemaining(20);
                row.setAiRemaining(5);
                row.setOperationsUsed(0);
                row.setAiUsed(0);
                row.setUsageResetAt(activity.nextReset());
                save(row);
                activity.audit(row, "auth.register", "", null, Map.of());
                return row;
            });
            redis.delete(codeKey);
            return new SignedIn(view(user), TokenSessionService.passwordVersion(user));
        }
    }

    @Override
    public Map<String, Long> sendPasswordResetCode(String email, String clientIp) {
        JavaMailSender sender = mail.getIfAvailable();
        if (sender == null || mailHost.isBlank() || from.isBlank()) {
            throw new BusinessException(503, "邮箱验证服务暂未配置");
        }
        cache.limit("reset:send:ip:" + JsonData.sha256(clientIp), 20, 3600);
        String digest = emailDigest(email);
        String normalized = email.toLowerCase(Locale.ROOT);
        String cooldown = cache.key("reset:cooldown:" + digest);
        Map<String, Long> response = Map.of("resend_after", resendSeconds, "expires_in", codeSeconds);
        try (RedisState.Lease ignored = resetLease(digest)) {
            // 已注册和未注册邮箱使用相同的响应；邮件发送移出请求线程。
            if (!Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(cooldown, "1", Duration.ofSeconds(resendSeconds)))) {
                throw new BusinessException(429, "请稍后再获取验证码");
            }
            User user = find(normalized);
            if (user == null || !"active".equals(user.getStatus())) return response;
            String code = String.format(Locale.ROOT, "%06d", RANDOM.nextInt(1_000_000));
            String nonce = randomHex(16);
            String codeKey = cache.key("reset:code:" + digest);
            String data = json.write(Map.of("nonce", nonce, "digest", JsonData.sha256(nonce + code),
                    "attempts", 0, "userId", user.getId(), "version", TokenSessionService.passwordVersion(user)));
            redis.opsForValue().set(codeKey, data, Duration.ofSeconds(codeSeconds));
            redis.delete(cache.key("reset:grant:" + digest));
            try {
                mailExecutor.execute(() -> {
                    try {
                        String current = redis.opsForValue().get(codeKey);
                        if (current != null && nonce.equals(json.read(current).path("nonce").asText())) {
                            sender.send(message -> RegistrationEmail.prepare(message, from, normalized, code, codeSeconds, true));
                        }
                    } catch (RuntimeException error) {
                        log.warn("密码重置验证码发送失败");
                    }
                });
            } catch (TaskRejectedException error) {
                redis.execute(CONSUME, List.of(codeKey), data);
                log.warn("密码重置验证码发送任务队列已满");
            }
            return response;
        }
    }

    @Override
    public Map<String, Object> verifyPasswordResetCode(PasswordResetVerifyDTO input, String clientIp) {
        cache.limit("reset:verify:ip:" + JsonData.sha256(clientIp), 30, 600);
        String digest = emailDigest(input.email());
        try (RedisState.Lease ignored = resetLease(digest)) {
            String codeKey = cache.key("reset:code:" + digest);
            JsonNode verified = verifyCode(codeKey, input.code());
            User user = matchingResetUser(input.email(), verified);
            // 验证码只能换取一次短时凭据，并且不能用于登录或注册。
            if (!Long.valueOf(1).equals(redis.execute(CONSUME, List.of(codeKey), json.write(verified)))) throw invalidReset();
            String token = randomHex(32);
            long expires = Math.min(600, codeSeconds);
            redis.opsForValue().set(cache.key("reset:grant:" + digest), json.write(Map.of(
                    "digest", JsonData.sha256(token), "userId", user.getId(),
                    "version", TokenSessionService.passwordVersion(user))), Duration.ofSeconds(expires));
            return Map.of("reset_token", token, "expires_in", expires);
        }
    }

    @Override
    public void resetPassword(PasswordResetDTO input, String clientIp) {
        cache.limit("reset:complete:ip:" + JsonData.sha256(clientIp), 20, 600);
        if (!input.password().equals(input.confirmPassword())) {
            throw new BusinessException(422, "两次输入的密码不一致");
        }
        String digest = emailDigest(input.email());
        try (RedisState.Lease ignored = resetLease(digest)) {
            String grantKey = cache.key("reset:grant:" + digest);
            String raw = redis.opsForValue().get(grantKey);
            if (raw == null) throw invalidReset();
            JsonNode grant = json.read(raw);
            if (!MessageDigest.isEqual(grant.path("digest").asText().getBytes(StandardCharsets.UTF_8),
                    JsonData.sha256(input.resetToken()).getBytes(StandardCharsets.UTF_8))) {
                throw invalidReset();
            }
            User user = matchingResetUser(input.email(), grant);
            String newHash = hash(input.password());
            if (!Long.valueOf(1).equals(redis.execute(CONSUME, List.of(grantKey), raw))) throw invalidReset();
            tokens.revokeLegacyAccountSessions(user.getId());
            transactions.executeWithoutResult(status -> {
                boolean changed = lambdaUpdate().eq(User::getId, user.getId())
                        .eq(User::getPasswordHash, user.getPasswordHash()).eq(User::getStatus, "active")
                        .set(User::getPasswordHash, newHash).update();
                if (!changed) throw invalidReset();
                activity.audit(user, "auth.password_reset", "", null, Map.of());
            });
            redis.delete(cache.key("reset:code:" + digest));
            tokens.notifyAccountChange(user.getId());
        }
    }

    private RedisState.Lease resetLease(String digest) {
        return cache.tryLease("reset:lock:" + digest, Duration.ofSeconds(30), 429, "正在处理，请稍后重试");
    }

    private User matchingResetUser(String email, JsonNode proof) {
        User user = find(email);
        if (user == null || !"active".equals(user.getStatus()) || !user.getId().equals(proof.path("userId").asText())
                || !TokenSessionService.passwordVersion(user).equals(proof.path("version").asText())) {
            throw invalidReset();
        }
        return user;
    }

    private static BusinessException invalidReset() {
        return new BusinessException(400, "密码重置凭据无效或已过期，请重新获取验证码");
    }

    @Override
    public AuthUserVO session(ClientIdentity identity) {
        if (identity.editor()) {
            return view(identity.user());
        }
        return identity.guest() ? AuthUserVO.guest() : null;
    }

    @Override
    public void logLogout(ClientIdentity identity) {
        if (identity.editor()) {
            activity.audit(identity.user(), "auth.logout", "", null, Map.of());
        }
    }

    private AuthUserVO view(User user) {
        return new AuthUserVO(user.getId(), user.getUsername(), user.getEmail(), user.getIdentity(),
                "editor", user.getIdentity() == 2, activity.usage(user));
    }

    private User find(String email) {
        return getOne(Wrappers.<User>lambdaQuery().eq(User::getEmail, email.toLowerCase(Locale.ROOT)));
    }

    private JsonNode verifyCode(String key, String code) {
        String raw = redis.opsForValue().get(key);
        if (raw == null) {
            throw new BusinessException(400, "验证码已过期，请重新获取");
        }
        ObjectNode data = (ObjectNode) json.read(raw);
        String nonce = data.path("nonce").asText();
        String expected = data.path("digest").asText();
        if (MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                JsonData.sha256(nonce + code).getBytes(StandardCharsets.UTF_8))) {
            return data;
        }
        int attempts = data.path("attempts").asInt() + 1;
        if (attempts >= 5) {
            redis.delete(key);
        } else {
            redis.execute(KEEP_TTL, List.of(key), json.write(data.put("attempts", attempts)));
        }
        throw new BusinessException(400, "验证码错误");
    }

    private static String emailDigest(String email) {
        return JsonData.sha256(email.toLowerCase(Locale.ROOT));
    }

    private static String randomHex(int count) {
        byte[] bytes = new byte[count];
        RANDOM.nextBytes(bytes);
        return HEX.formatHex(bytes);
    }

    private static String hash(String password) {
        String salt = randomHex(16);
        return "scrypt$" + salt + "$" + HEX.formatHex(derive(password, HEX.parseHex(salt)));
    }

    private static boolean verify(String password, String encoded) {
        String[] parts = encoded.split("\\$", -1);
        if (parts.length != 3 || !"scrypt".equals(parts[0]) || parts[1].length() != 32 || parts[2].length() != 64) {
            return false;
        }
        try {
            return MessageDigest.isEqual(HEX.parseHex(parts[2]), derive(password, HEX.parseHex(parts[1])));
        } catch (IllegalArgumentException error) {
            return false;
        }
    }

    private static byte[] derive(String password, byte[] salt) {
        return SCrypt.generate(password.getBytes(StandardCharsets.UTF_8), salt, 16384, 8, 1, 32);
    }
}
