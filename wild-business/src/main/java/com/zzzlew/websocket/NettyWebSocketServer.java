package com.zzzlew.websocket;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zzzlew.config.WebSocketProperties;
import com.zzzlew.security.TokenSessionService;
import com.zzzlew.security.WebOrigin;
import com.zzzlew.server.PresenceService;
import io.netty.bootstrap.ServerBootstrap;
import io.netty.channel.*;
import io.netty.channel.group.ChannelGroup;
import io.netty.channel.group.DefaultChannelGroup;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import io.netty.util.concurrent.DefaultEventExecutorGroup;
import io.netty.util.concurrent.DefaultThreadFactory;
import io.netty.util.concurrent.GlobalEventExecutor;
import io.netty.util.concurrent.RejectedExecutionHandlers;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

@Slf4j
@Component
@RequiredArgsConstructor
public class NettyWebSocketServer implements SmartLifecycle {
    private final WebSocketProperties properties;
    private final TokenSessionService tokens;
    private final WebOrigin origin;
    private final PresenceService presence;
    private final WebSocketConnectionRegistry registry;
    private final ObjectMapper json;
    private final AtomicBoolean refreshScheduled = new AtomicBoolean();

    private Channel listener;
    private ChannelGroup children;
    private EventLoopGroup boss;
    private EventLoopGroup worker;
    private DefaultEventExecutorGroup business;
    private ScheduledExecutorService broadcasts;
    private volatile boolean running;

    @Override
    public synchronized void start() {
        if (running) {
            return;
        }
        try {
            boss = new NioEventLoopGroup(1, new DefaultThreadFactory("wild-ws-accept"));
            worker = new NioEventLoopGroup(0, new DefaultThreadFactory("wild-ws-io"));
            business = new DefaultEventExecutorGroup(8, new DefaultThreadFactory("wild-ws-business"), 256,
                    RejectedExecutionHandlers.reject());
            children = new DefaultChannelGroup("wild-ws", GlobalEventExecutor.INSTANCE, true);
            broadcasts = Executors.newSingleThreadScheduledExecutor(new DefaultThreadFactory("wild-ws-presence"));
            WebSocketChannelInitializer pipeline = new WebSocketChannelInitializer(business, children,
                    tokens, origin, presence, registry, json, this::refreshPresence, properties);
            listener = new ServerBootstrap().group(boss, worker).channel(NioServerSocketChannel.class)
                    .option(ChannelOption.SO_BACKLOG, 256).childOption(ChannelOption.TCP_NODELAY, true)
                    .childOption(ChannelOption.WRITE_BUFFER_WATER_MARK, new WriteBufferWaterMark(32 * 1024, 128 * 1024))
                    .childHandler(pipeline).bind(properties.host(), properties.port()).syncUninterruptibly().channel();
            running = true;
            broadcasts.scheduleWithFixedDelay(this::broadcast, 0, 20, TimeUnit.SECONDS);
            log.info("Netty WebSocket 监听 {}:{}{}", properties.host(), properties.port(), WebSocketChannelInitializer.PATH);
        } catch (Exception error) {
            stop();
            throw new IllegalStateException("Netty WebSocket 无法绑定端口", error);
        }
    }

    public void refreshPresence() {
        ScheduledExecutorService executor = broadcasts;
        if (!running || executor == null || !refreshScheduled.compareAndSet(false, true)) {
            return;
        }
        try {
            executor.schedule(() -> {
                refreshScheduled.set(false);
                broadcast();
            }, 100, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException error) {
            refreshScheduled.set(false);
        }
    }

    private void broadcast() {
        if (!running || !properties.presenceEnabled()) {
            return;
        }
        try {
            PresenceService.Snapshot snapshot = presence.snapshot();
            registry.publishPresence(json.writeValueAsString(presence.publicSnapshot(snapshot, false)),
                    json.writeValueAsString(presence.publicSnapshot(snapshot, true)));
        } catch (Exception error) {
            log.debug("在线状态同步暂不可用，等待下一次刷新", error);
        }
    }

    @Override
    public synchronized void stop() {
        running = false;
        if (broadcasts != null) {
            broadcasts.shutdownNow();
            broadcasts = null;
        }
        if (listener != null) {
            listener.close().awaitUninterruptibly();
            listener = null;
        }
        if (children != null) {
            children.close().awaitUninterruptibly();
            children = null;
        }
        if (business != null) {
            business.shutdownGracefully(0, 5, TimeUnit.SECONDS).awaitUninterruptibly();
            business = null;
        }
        if (worker != null) {
            worker.shutdownGracefully(0, 5, TimeUnit.SECONDS).awaitUninterruptibly();
            worker = null;
        }
        if (boss != null) {
            boss.shutdownGracefully(0, 5, TimeUnit.SECONDS).awaitUninterruptibly();
            boss = null;
        }
        refreshScheduled.set(false);
    }

    @Override
    public void stop(Runnable callback) {
        try {
            stop();
        } finally {
            callback.run();
        }
    }

    @Override
    public boolean isRunning() {
        return running;
    }
}
