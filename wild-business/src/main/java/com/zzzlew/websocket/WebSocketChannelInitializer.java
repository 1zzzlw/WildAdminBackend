package com.zzzlew.websocket;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zzzlew.config.WebSocketProperties;
import com.zzzlew.security.ClientIdentity;
import com.zzzlew.security.TokenSessionService;
import com.zzzlew.security.WebOrigin;
import com.zzzlew.server.PresenceService;
import io.netty.buffer.Unpooled;
import io.netty.channel.*;
import io.netty.channel.group.ChannelGroup;
import io.netty.channel.socket.SocketChannel;
import io.netty.handler.codec.http.*;
import io.netty.handler.codec.http.cookie.Cookie;
import io.netty.handler.codec.http.cookie.ServerCookieDecoder;
import io.netty.handler.codec.http.websocketx.*;
import io.netty.handler.ipfilter.IpFilterRuleType;
import io.netty.handler.ipfilter.IpSubnetFilterRule;
import io.netty.handler.timeout.IdleStateHandler;
import io.netty.util.AttributeKey;
import io.netty.util.NetUtil;
import io.netty.util.concurrent.EventExecutorGroup;
import org.springframework.dao.DataAccessException;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

public class WebSocketChannelInitializer extends ChannelInitializer<SocketChannel> {
    public static final String PATH = "/ws/presence";
    private static final int MAX_FRAME = 1024 * 1024;
    static final AttributeKey<HandshakeIdentity> IDENTITY = AttributeKey.valueOf("wild.handshake");

    record HandshakeIdentity(ClientIdentity identity, InetAddress address, String displayName) {
    }

    private final EventExecutorGroup business;
    private final ChannelGroup children;
    private final TokenSessionService tokens;
    private final WebOrigin origin;
    private final PresenceService presence;
    private final WebSocketConnectionRegistry registry;
    private final ObjectMapper json;
    private final Runnable refresh;
    private final List<IpSubnetFilterRule> proxies;

    public WebSocketChannelInitializer(EventExecutorGroup business, ChannelGroup children,
                                       TokenSessionService tokens, WebOrigin origin, PresenceService presence,
                                       WebSocketConnectionRegistry registry, ObjectMapper json,
                                       Runnable refresh, WebSocketProperties properties) {
        this.business = business;
        this.children = children;
        this.tokens = tokens;
        this.origin = origin;
        this.presence = presence;
        this.registry = registry;
        this.json = json;
        this.refresh = refresh;
        this.proxies = proxies(properties.trustedProxies());
    }

    @Override
    protected void initChannel(SocketChannel channel) {
        children.add(channel);
        channel.pipeline().addLast(new IdleStateHandler(90, 0, 0, TimeUnit.SECONDS));
        channel.pipeline().addLast(new HttpServerCodec(4096, 8192, 8192));
        channel.pipeline().addLast(new HttpObjectAggregator(16 * 1024));
        channel.pipeline().addLast(business, new HandshakeHandler());
        channel.pipeline().addLast(new WebSocketServerProtocolHandler(WebSocketServerProtocolConfig.newBuilder()
                .websocketPath(PATH).checkStartsWith(false).allowExtensions(false).maxFramePayloadLength(MAX_FRAME)
                .handshakeTimeoutMillis(10_000).build()));
        channel.pipeline().addLast(new WebSocketFrameAggregator(MAX_FRAME));
        channel.pipeline().addLast(business,
                new WebSocketFrameHandler(tokens, presence, registry, json, refresh));
    }

    private final class HandshakeHandler extends SimpleChannelInboundHandler<FullHttpRequest> {
        @Override
        protected void channelRead0(ChannelHandlerContext context, FullHttpRequest request) {
            QueryStringDecoder query;
            try {
                query = new QueryStringDecoder(request.uri());
                if (!PATH.equals(query.path())) {
                    reject(context, HttpResponseStatus.NOT_FOUND);
                    return;
                }
            } catch (IllegalArgumentException error) {
                reject(context, HttpResponseStatus.BAD_REQUEST);
                return;
            }
            if (!request.decoderResult().isSuccess() || !HttpMethod.GET.equals(request.method())
                    || !HttpHeaderValues.WEBSOCKET.toString().equalsIgnoreCase(request.headers().get(HttpHeaderNames.UPGRADE))) {
                reject(context, HttpResponseStatus.BAD_REQUEST);
                return;
            }
            if (!origin.allows(request.headers().get(HttpHeaderNames.ORIGIN), request.headers().get(HttpHeaderNames.HOST))) {
                reject(context, HttpResponseStatus.FORBIDDEN);
                return;
            }
            String name = query.parameters().getOrDefault("visitor_name", List.of("")).get(0);
            ClientIdentity identity;
            try {
                identity = tokens.resolve(cookie(request));
            } catch (DataAccessException error) {
                reject(context, HttpResponseStatus.SERVICE_UNAVAILABLE);
                return;
            }
            context.channel().attr(IDENTITY).set(new HandshakeIdentity(identity, address(context, request), name));
            // 路径已经严格核对，去掉查询串后交给 Netty 的 Upgrade 处理器。
            context.fireChannelRead(request.setUri(PATH).retain());
            context.pipeline().remove(this);
        }

        private String cookie(FullHttpRequest request) {
            for (String header : request.headers().getAll(HttpHeaderNames.COOKIE)) {
                for (Cookie cookie : ServerCookieDecoder.STRICT.decode(header)) {
                    if (TokenSessionService.COOKIE.equals(cookie.name())) {
                        return cookie.value();
                    }
                }
            }
            return null;
        }

        private InetAddress address(ChannelHandlerContext context, FullHttpRequest request) {
            InetAddress peer = ((InetSocketAddress) context.channel().remoteAddress()).getAddress();
            String forwarded = request.headers().get("X-Forwarded-For");
            if (forwarded == null) {
                return peer;
            }
            String[] hops = forwarded.split(",");
            for (int index = hops.length - 1; index >= 0 && trusted(peer); index--) {
                byte[] bytes = NetUtil.createByteArrayFromIpAddressString(hops[index].strip());
                if (bytes == null) {
                    break;
                }
                try {
                    peer = InetAddress.getByAddress(bytes);
                } catch (UnknownHostException error) {
                    break;
                }
            }
            return peer;
        }

        private boolean trusted(InetAddress address) {
            InetSocketAddress socket = new InetSocketAddress(address, 0);
            return proxies.stream().anyMatch(rule -> rule.matches(socket));
        }
    }

    private static void reject(ChannelHandlerContext context, HttpResponseStatus status) {
        FullHttpResponse response = new DefaultFullHttpResponse(HttpVersion.HTTP_1_1, status, Unpooled.EMPTY_BUFFER);
        response.headers().setInt(HttpHeaderNames.CONTENT_LENGTH, 0);
        context.writeAndFlush(response).addListener(ChannelFutureListener.CLOSE);
    }

    private static List<IpSubnetFilterRule> proxies(String configured) {
        List<IpSubnetFilterRule> result = new ArrayList<>();
        for (String value : configured.split(",")) {
            if (!value.isBlank()) {
                String[] parts = value.strip().split("/", 2);
                result.add(new IpSubnetFilterRule(parts[0], Integer.parseInt(parts[1]), IpFilterRuleType.ACCEPT));
            }
        }
        return List.copyOf(result);
    }
}
