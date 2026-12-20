package com.zzzlew.websocket;

import com.zzzlew.security.ClientIdentity;
import io.netty.channel.Channel;
import io.netty.channel.ChannelId;
import io.netty.handler.codec.http.websocketx.TextWebSocketFrame;
import io.netty.util.AttributeKey;
import org.springframework.stereotype.Component;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class WebSocketConnectionRegistry {
    private static final AttributeKey<String> LAST_PRESENCE = AttributeKey.valueOf("wild.last-presence");

    private record Session(Channel channel, ClientIdentity identity) {
    }

    private final ConcurrentHashMap<ChannelId, Session> channels = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Set<ChannelId>> users = new ConcurrentHashMap<>();

    public void add(Channel channel, ClientIdentity identity) {
        channels.put(channel.id(), new Session(channel, identity));
        if (identity.userId() != null) {
            users.compute(identity.userId(), (key, ids) -> {
                Set<ChannelId> entries = ids == null ? ConcurrentHashMap.newKeySet() : ids;
                entries.add(channel.id());
                return entries;
            });
        }
    }

    public void remove(Channel channel) {
        Session removed = channels.remove(channel.id());
        if (removed != null && removed.identity().userId() != null) {
            users.computeIfPresent(removed.identity().userId(), (key, ids) -> {
                ids.remove(channel.id());
                return ids.isEmpty() ? null : ids;
            });
        }
    }

    public void revoke(String message) {
        if (message.startsWith("user:")) {
            Set<ChannelId> ids = users.get(message.substring(5));
            if (ids != null) {
                for (ChannelId id : ids) {
                    Session session = channels.get(id);
                    if (session != null) {
                        session.channel().close();
                    }
                }
            }
        } else if (message.startsWith("token:")) {
            String digest = message.substring(6);
            for (Session session : channels.values()) {
                if (digest.equals(session.identity().tokenDigest())) {
                    session.channel().close();
                }
            }
        }
    }

    public void publishPresence(String publicText, String editorText) {
        for (Session session : channels.values()) {
            Channel channel = session.channel();
            String text = session.identity().editor() ? editorText : publicText;
            channel.eventLoop().execute(() -> {
                if (!channel.isActive() || text.equals(channel.attr(LAST_PRESENCE).get())) {
                    return;
                }
                if (!channel.isWritable()) {
                    channel.close();
                    return;
                }
                channel.attr(LAST_PRESENCE).set(text);
                channel.writeAndFlush(new TextWebSocketFrame(text));
            });
        }
    }
}
