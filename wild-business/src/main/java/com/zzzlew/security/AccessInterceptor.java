package com.zzzlew.security;

import com.zzzlew.exception.BusinessException;
import com.zzzlew.server.AccountActivityService;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import java.util.Locale;
import java.util.Map;

@Slf4j
@Component
@RequiredArgsConstructor
public class AccessInterceptor implements HandlerInterceptor {
    private final TokenSessionService sessions;
    private final WebOrigin origin;
    private final AccountActivityService activity;

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        String path = request.getServletPath();
        boolean read = isRead(request);
        if (!read && !origin.allows(request.getHeader("Origin"), request.getHeader("Host"))) {
            throw new BusinessException(403, "不允许的请求来源");
        }
        if (path.startsWith("/api/auth/")) {
            return true;
        }
        ClientIdentity actor = sessions.resolve(token(request));
        request.setAttribute("actor", actor);
        if (!read || path.startsWith("/api/admin/")) {
            AccessControl.requireEditor(actor);
        }
        if (path.startsWith("/api/admin/")) {
            AccessControl.requireAdmin(actor);
        }
        return true;
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response,
                                Object handler, Exception error) {
        String path = request.getServletPath();
        ClientIdentity actor = (ClientIdentity) request.getAttribute("actor");
        if (error != null || actor == null || !actor.editor() || response.getStatus() >= 400
                || path.startsWith("/api/scenes") || path.startsWith("/api/admin/") || isRead(request)) {
            return;
        }
        try {
            activity.audit(actor.user(), "http." + request.getMethod().toLowerCase(Locale.ROOT), path, null,
                    Map.of("method", request.getMethod(), "status", response.getStatus()));
        } catch (DataAccessException failure) {
            log.warn("业务请求完成，补充审计写入失败");
        }
    }

    public static String token(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies != null) {
            for (Cookie cookie : cookies) {
                if (TokenSessionService.COOKIE.equals(cookie.getName())) {
                    return cookie.getValue();
                }
            }
        }
        return null;
    }

    private static boolean isRead(HttpServletRequest request) {
        return switch (request.getMethod()) {
            case "GET", "HEAD", "OPTIONS" -> true;
            default -> false;
        };
    }
}
