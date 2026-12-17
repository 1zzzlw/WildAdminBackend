package com.zzzlew.server.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.spring.service.impl.ServiceImpl;
import com.fasterxml.jackson.databind.JsonNode;
import com.zzzlew.domain.dto.UserLoginDTO;
import com.zzzlew.domain.dto.UserRegisterDTO;
import com.zzzlew.domain.entity.User;
import com.zzzlew.domain.vo.AuthUserVO;
import com.zzzlew.exception.BusinessException;
import com.zzzlew.mapper.UserMapper;
import com.zzzlew.security.ClientIdentity;
import com.zzzlew.server.UserService;
import com.zzzlew.server.AccountActivityService;
import com.zzzlew.utils.JsonData;
import com.zzzlew.utils.RedisState;
import org.bouncycastle.crypto.generators.SCrypt;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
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
    private final String from;
    private final String mailHost;
    private final long codeSeconds;
    private final long resendSeconds;

    public UserServiceImpl(StringRedisTemplate redis, RedisState cache, JsonData json,
                           AccountActivityService activity, ObjectProvider<JavaMailSender> mail, TransactionTemplate transactions,
                           @Value("${wild.mail.from:}") String from, @Value("${spring.mail.host:}") String mailHost,
                           @Value("${wild.mail.code-seconds:600}") long codeSeconds,
                           @Value("${wild.mail.resend-seconds:60}") long resendSeconds) {
        this.redis = redis;
        this.cache = cache;
        this.json = json;
        this.activity = activity;
        this.mail = mail;
        this.transactions = transactions;
        this.from = from;
        this.mailHost = mailHost;
        this.codeSeconds = codeSeconds;
        this.resendSeconds = resendSeconds;
    }

    @Override
    public AuthUserVO login(UserLoginDTO input, String clientIp) {
        cache.limit("login:" + JsonData.sha256(clientIp), 30, 60);
        User user = find(input.email());
        String encoded = user == null ? "scrypt$" + "00".repeat(16) + "$" + "00".repeat(32) : user.getPasswordHash();
        boolean verified = verify(input.password(), encoded);
        if (user == null || !verified || !"active".equals(user.getStatus())) {
            throw new BusinessException(401, "邮箱或密码错误");
        }
        activity.audit(user, "auth.login", "", null, Map.of());
        return view(user);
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
            SimpleMailMessage message = new SimpleMailMessage();
            message.setFrom(from);
            message.setTo(email.toLowerCase(Locale.ROOT));
            message.setSubject("WildAgent 注册验证码");
            message.setText("你的 WildAgent 注册验证码为 " + code + "，有效期 " + codeSeconds + " 秒。");
            sender.send(message);
        } catch (MailException error) {
            redis.delete(List.of(codeKey, cooldown));
            throw new BusinessException(503, "验证码发送失败，请稍后重试");
        }
        return Map.of("resend_after", resendSeconds, "expires_in", codeSeconds);
    }

    @Override
    public AuthUserVO register(UserRegisterDTO input) {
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
            return view(user);
        }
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

    private void verifyCode(String key, String code) {
        String raw = redis.opsForValue().get(key);
        if (raw == null) {
            throw new BusinessException(400, "验证码已过期，请重新获取");
        }
        JsonNode data = json.read(raw);
        String nonce = data.path("nonce").asText();
        String expected = data.path("digest").asText();
        if (MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                JsonData.sha256(nonce + code).getBytes(StandardCharsets.UTF_8))) {
            return;
        }
        int attempts = data.path("attempts").asInt() + 1;
        if (attempts >= 5) {
            redis.delete(key);
        } else {
            redis.execute(KEEP_TTL, List.of(key), json.write(Map.of("nonce", nonce, "digest", expected, "attempts", attempts)));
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
