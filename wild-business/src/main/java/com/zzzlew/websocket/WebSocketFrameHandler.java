package com.zzzlew.websocket;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import com.zzzlew.exception.BusinessException;
import com.zzzlew.security.ClientIdentity;
import com.zzzlew.security.TokenSessionService;
import com.zzzlew.server.PresenceService;
import io.netty.channel.*;
import io.netty.handler.codec.http.websocketx.CloseWebSocketFrame;
import io.netty.handler.codec.http.websocketx.TextWebSocketFrame;
import io.netty.handler.codec.http.websocketx.WebSocketFrame;
import io.netty.handler.codec.http.websocketx.WebSocketServerProtocolHandler;
import io.netty.handler.timeout.IdleStateEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;

@Slf4j
@RequiredArgsConstructor
final class WebSocketFrameHandler extends SimpleChannelInboundHandler<WebSocketFrame> {
    private final TokenSessionService tokens;
    private final PresenceService presence;
    private final WebSocketConnectionRegistry registry;
    private final ObjectMapper json;
    private final Runnable refresh;
    private ClientIdentity handshake = ClientIdentity.ANONYMOUS;
    private PresenceService.Client client;
    private boolean upgraded;

    @Override
    public void userEventTriggered(ChannelHandlerContext context, Object event) throws Exception {
        if (event instanceof WebSocketServerProtocolHandler.HandshakeComplete) {
            WebSocketChannelInitializer.HandshakeIdentity identity =
                    context.channel().attr(WebSocketChannelInitializer.IDENTITY).getAndSet(null);
            if (identity == null || !context.channel().isActive()) {
                context.close();
                return;
            }
            handshake = identity.identity();
            upgraded = true;
            if (!validConnection()) {
                close(context, 1008, "session expired");
                return;
            }
            client = presence.connect(handshake, identity.address(), TextNode.valueOf(identity.displayName()));
            registry.add(context.channel(), handshake);
            refresh.run();
        } else if (event instanceof IdleStateEvent) {
            if (upgraded) {
                send(context, event("network_error").put("error", "心跳超时，连接已断开").put("reason", "heartbeat_timeout"));
                close(context, 1000, "heartbeat timeout");
            } else {
                context.close();
            }
        } else {
            super.userEventTriggered(context, event);
        }
    }

    @Override
    protected void channelRead0(ChannelHandlerContext context, WebSocketFrame frame) throws Exception {
        if (!(frame instanceof TextWebSocketFrame text)) {
            close(context, 1003, "text frames only");
            return;
        }
        if (!validConnection()) {
            close(context, 1008, "session expired");
            return;
        }
        presence.touch(client);
        JsonNode message;
        try {
            message = json.readTree(text.text());
        } catch (JsonProcessingException error) {
            message = null;
        }
        if (message == null || !message.isObject()) {
            send(context, event("error").putNull("request_id").put("error", "消息格式错误，需要 JSON 对象"));
            return;
        }
        JsonNode version = message.path("protocol_version");
        if (!version.isMissingNode() && !version.isNull() && !"1.0".equals(version.asText())) {
            sendError(context, message, "unsupported_protocol_version", "不支持的 Agent 协议版本");
            return;
        }
        String type = message.path("type").asText();
        try {
            switch (type) {
                case "ping" -> {
                    ObjectNode pong = event("pong").put("timestamp", System.currentTimeMillis());
                    if (message.has("timestamp")) {
                        pong.set("timestamp", message.get("timestamp"));
                    }
                    send(context, pong);
                }
                case "presence_identify" -> client = presence.identify(client, message.path("display_name"));
                case "presence_activity" -> client = presence.updateActivity(client, handshake, message);
                case "user_message", "stop_generation", "resume_generation" -> {
                    if ("resume_generation".equals(type) && message.path("request_id").asText().isEmpty()) {
                        break;
                    }
                    if (handshake.editor()) {
                        sendError(context, message, "agent_unavailable", "当前 Java 服务尚未接入 Agent");
                    } else {
                        sendError(context, message, "permission_denied", "请使用账号密码登录后操作");
                    }
                }
                default -> sendError(context, message, "invalid_request", "未知消息类型");
            }
        } catch (BusinessException error) {
            sendError(context, message, error.status() == 401 || error.status() == 403 || error.status() == 404
                    ? "permission_denied" : "invalid_input", error.getMessage());
        }
    }

    private boolean validConnection() {
        if (handshake.tokenDigest() == null) {
            return true;
        }
        ClientIdentity latest = tokens.resolveDigest(handshake.tokenDigest());
        if (latest.tokenDigest() == null || latest.guest() != handshake.guest()) {
            return false;
        }
        return !latest.editor() || latest.admin() == handshake.admin();
    }

    @Override
    public void channelInactive(ChannelHandlerContext context) throws Exception {
        registry.remove(context.channel());
        try {
            presence.disconnect(client);
        } catch (DataAccessException error) {
            log.debug("在线记录将在 TTL 到期时被移除");
        } finally {
            refresh.run();
            super.channelInactive(context);
        }
    }

    @Override
    public void exceptionCaught(ChannelHandlerContext context, Throwable error) {
        log.debug("WebSocket 连接关闭，原因类型为 {}", error.getClass().getSimpleName());
        context.close();
    }

    private void sendError(ChannelHandlerContext context, JsonNode message, String code, String detail) throws JsonProcessingException {
        ObjectNode response = event("error").put("code", code).put("error", detail);
        response.set("request_id", message.path("request_id").isTextual() ? message.get("request_id") : null);
        if (message.path("session_id").isTextual()) {
            response.set("session_id", message.get("session_id"));
        }
        send(context, response);
    }

    private ObjectNode event(String type) {
        return json.createObjectNode().put("type", type).put("protocol_version", "1.0");
    }

    private void send(ChannelHandlerContext context, ObjectNode payload) throws JsonProcessingException {
        if (!context.channel().isWritable()) {
            close(context, 1013, "slow connection");
            return;
        }
        context.writeAndFlush(new TextWebSocketFrame(json.writeValueAsString(payload)));
    }

    private void close(ChannelHandlerContext context, int status, String reason) {
        context.writeAndFlush(new CloseWebSocketFrame(status, reason)).addListener(ChannelFutureListener.CLOSE);
    }
}
