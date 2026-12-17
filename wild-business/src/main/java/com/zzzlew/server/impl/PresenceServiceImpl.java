package com.zzzlew.server.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.zzzlew.config.WebSocketProperties;
import com.zzzlew.domain.entity.ConversationSession;
import com.zzzlew.exception.BusinessException;
import com.zzzlew.security.AccessControl;
import com.zzzlew.security.ClientIdentity;
import com.zzzlew.security.SessionAccess;
import com.zzzlew.server.PresenceService;
import com.zzzlew.utils.RedisState;
import com.zzzlew.utils.GeoIpLookup;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.net.InetAddress;
import java.time.Duration;
import java.util.*;

@Service
@RequiredArgsConstructor
public class PresenceServiceImpl implements PresenceService {
    private static final String INDEX = "business:presence:connections";
    private static final Duration TTL = Duration.ofSeconds(120);
    private static final Set<String> ACTIVITIES = Set.of("active", "idle", "generating");
    private static final DefaultRedisScript<Long> SAVE = new DefaultRedisScript<>("""
            redis.call('SET', KEYS[1], ARGV[1], 'EX', ARGV[2])
            return redis.call('ZADD', KEYS[2], ARGV[3], ARGV[4])
            """, Long.class);
    private static final DefaultRedisScript<Long> TOUCH = new DefaultRedisScript<>("""
            if redis.call('EXPIRE', KEYS[1], ARGV[1]) == 1 then
                redis.call('ZADD', KEYS[2], ARGV[2], ARGV[3])
                return 1
            end
            return 0
            """, Long.class);
    private static final DefaultRedisScript<Long> REMOVE = new DefaultRedisScript<>("""
            redis.call('DEL', KEYS[1])
            return redis.call('ZREM', KEYS[2], ARGV[1])
            """, Long.class);

    private final WebSocketProperties properties;
    private final StringRedisTemplate redis;
    private final RedisState state;
    private final ObjectMapper json;
    private final GeoIpLookup geo;
    private final SessionAccess sessions;

    @Override
    public Client connect(ClientIdentity identity, InetAddress address, JsonNode name) {
        if (!properties.presenceEnabled() || (!identity.editor() && !identity.guest())) {
            return null;
        }
        Client client = Client.builder().id(UUID.randomUUID().toString()).displayName(displayName(name))
                .maskedIp(geo.mask(address)).region(geo.region(address)).connectedAt(System.currentTimeMillis())
                .userId(identity.userId()).username(identity.editor() ? identity.user().getUsername() : "游客")
                .editor(identity.editor()).activity("idle")
                .guestSessionId(identity.guest() ? identity.tokenDigest() : null).build();
        save(client);
        return client;
    }

    @Override
    public Client identify(Client client, JsonNode name) {
        if (client == null) {
            return null;
        }
        Client updated = client.toBuilder().displayName(displayName(name)).build();
        save(updated);
        return updated;
    }

    @Override
    public Client updateActivity(Client client, ClientIdentity identity, JsonNode message) {
        JsonNode sessionNode = message.path("session_id");
        JsonNode stateNode = message.path("activity");
        if (!stateNode.isTextual() || !ACTIVITIES.contains(stateNode.asText())
                || (!sessionNode.isMissingNode() && !sessionNode.isNull() && !sessionNode.isTextual())) {
            throw new BusinessException(400, "无效的会话活动状态");
        }
        String sessionId = sessionNode.asText(null);
        String ownerId = null;
        if (sessionId != null) {
            AccessControl.requireEditor(identity);
            ConversationSession session = sessions.visible(sessionId, identity);
            ownerId = session == null ? identity.userId() : session.getOwnerId();
        }
        if (client == null) {
            return null;
        }
        Client updated = client.toBuilder().sessionId(sessionId).activity(sessionId == null ? "idle" : stateNode.asText())
                .activityAt(System.currentTimeMillis()).sessionOwnerId(ownerId).build();
        save(updated);
        return updated;
    }

    @Override
    public void touch(Client client) {
        if (client == null) {
            return;
        }
        Long touched = redis.execute(TOUCH, keys(client), Long.toString(TTL.toSeconds()), expiry(), client.id());
        if (!Long.valueOf(1).equals(touched)) {
            save(client);
        }
    }

    @Override
    public void disconnect(Client client) {
        if (client != null) {
            redis.execute(REMOVE, keys(client), client.id());
            changed();
        }
    }

    @Override
    public Snapshot snapshot() {
        if (!properties.presenceEnabled()) {
            return new Snapshot(0, List.of());
        }
        long now = System.currentTimeMillis();
        String index = state.key(INDEX);
        redis.opsForZSet().removeRangeByScore(index, Double.NEGATIVE_INFINITY, now);
        Set<String> active = redis.opsForZSet().rangeByScore(index, now + 1.0, Double.POSITIVE_INFINITY);
        if (active == null || active.isEmpty()) {
            return new Snapshot(0, List.of());
        }
        List<Client> editors = new ArrayList<>();
        Set<String> users = new HashSet<>();
        Map<String, Client> guests = new HashMap<>();
        List<String> keys = active.stream().map(this::clientKey).toList();
        for (int start = 0; start < keys.size(); start += 512) {
            List<String> values = redis.opsForValue().multiGet(keys.subList(start, Math.min(start + 512, keys.size())));
            if (values == null) {
                continue;
            }
            for (String value : values) {
                Client client = read(value);
                if (client == null) {
                    continue;
                }
                if (now - client.activityAt() >= 60_000 && !"idle".equals(client.activity())) {
                    client = client.toBuilder().activity("idle").build();
                }
                if (client.userId() != null) {
                    users.add(client.userId());
                    editors.add(client);
                } else if (client.guestSessionId() != null) {
                    Client guest = client;
                    guests.merge(guest.guestSessionId(), guest,
                            (previous, latest) -> previous.connectedAt() > latest.connectedAt() ? previous : latest);
                }
            }
        }
        editors.addAll(guests.values());
        editors.sort(Comparator.comparingLong(Client::connectedAt).thenComparing(Client::id));
        return new Snapshot(users.size() + guests.size(), editors);
    }

    @Override
    public ObjectNode publicSnapshot(Snapshot snapshot, boolean editor) {
        ObjectNode result = json.createObjectNode().put("type", "presence_update").put("protocol_version", "1.0")
                .put("online_count", snapshot.onlineCount()).put("session_activity_supported", true);
        var clients = result.putArray("clients");
        for (Client client : snapshot.clients()) {
            boolean redact = !editor && client.sessionOwnerId() != null;
            clients.addObject().put("id", client.id()).put("display_name", client.displayName())
                    .put("masked_ip", client.maskedIp()).put("region", client.region()).put("connected_at", client.connectedAt())
                    .put("user_id", client.userId()).put("username", client.username()).put("can_edit", client.editor())
                    .put("session_id", redact ? null : client.sessionId()).put("activity", redact ? "idle" : client.activity());
        }
        return result;
    }

    private void save(Client client) {
        try {
            redis.execute(SAVE, keys(client), json.writeValueAsString(client), Long.toString(TTL.toSeconds()), expiry(), client.id());
        } catch (com.fasterxml.jackson.core.JsonProcessingException error) {
            throw new IllegalStateException("在线记录无法序列化", error);
        }
        changed();
    }

    private Client read(String value) {
        if (value == null) {
            return null;
        }
        try {
            return json.readValue(value, Client.class);
        } catch (com.fasterxml.jackson.core.JsonProcessingException error) {
            return null;
        }
    }

    private void changed() {
        redis.convertAndSend(state.key(CHANGE_TOPIC), "refresh");
    }

    private List<String> keys(Client client) {
        return List.of(clientKey(client.id()), state.key(INDEX));
    }

    private String clientKey(String id) {
        return state.key("business:presence:client:" + id);
    }

    private static String expiry() {
        return Long.toString(System.currentTimeMillis() + TTL.toMillis());
    }

    private static String displayName(JsonNode value) {
        String name = value.isTextual() ? value.asText().strip().replaceAll("(?U)\\s+", " ") : "";
        int length = Math.min(24, name.codePointCount(0, name.length()));
        return length == 0 ? "访客" : name.substring(0, name.offsetByCodePoints(0, length));
    }
}
