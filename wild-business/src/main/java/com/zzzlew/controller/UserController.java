package com.zzzlew.controller;

import com.fasterxml.jackson.databind.node.NullNode;
import com.zzzlew.domain.dto.EmailCodeDTO;
import com.zzzlew.domain.dto.PasswordResetDTO;
import com.zzzlew.domain.dto.PasswordResetVerifyDTO;
import com.zzzlew.domain.dto.UserLoginDTO;
import com.zzzlew.domain.dto.UserRegisterDTO;
import com.zzzlew.domain.vo.AuthUserVO;
import com.zzzlew.security.AccessInterceptor;
import com.zzzlew.security.ClientIdentity;
import com.zzzlew.security.TokenSessionService;
import com.zzzlew.server.UserService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;
import java.util.Map;

@RestController
@RequestMapping("/api/auth")
public class UserController {
    private final UserService users;
    private final TokenSessionService tokens;
    private final boolean secureCookie;

    public UserController(UserService users, TokenSessionService tokens,
                          @Value("${wild.web.secure-cookie:false}") boolean secureCookie) {
        this.users = users;
        this.tokens = tokens;
        this.secureCookie = secureCookie;
    }

    @PostMapping("/login")
    public ResponseEntity<AuthUserVO> login(@Valid @RequestBody UserLoginDTO body, HttpServletRequest request) {
        return signedIn(users.login(body, request.getRemoteAddr()), request, 200);
    }

    @PostMapping("/register")
    public ResponseEntity<AuthUserVO> register(@Valid @RequestBody UserRegisterDTO body, HttpServletRequest request) {
        return signedIn(users.register(body), request, 201);
    }

    @PostMapping("/email-code")
    public Map<String, Long> emailCode(@Valid @RequestBody EmailCodeDTO body, HttpServletRequest request) {
        return users.sendEmailCode(body.email(), request.getRemoteAddr());
    }

    @PostMapping("/password-reset/email-code")
    public ResponseEntity<Map<String, Long>> passwordResetCode(@Valid @RequestBody EmailCodeDTO body,
                                                               HttpServletRequest request) {
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(users.sendPasswordResetCode(body.email(), request.getRemoteAddr()));
    }

    @PostMapping("/password-reset/verify")
    public ResponseEntity<Map<String, Object>> verifyPasswordReset(@Valid @RequestBody PasswordResetVerifyDTO body,
                                                                    HttpServletRequest request) {
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(users.verifyPasswordResetCode(body, request.getRemoteAddr()));
    }

    @PostMapping("/password-reset")
    public ResponseEntity<Map<String, Boolean>> passwordReset(@Valid @RequestBody PasswordResetDTO body,
                                                               HttpServletRequest request) {
        users.resetPassword(body, request.getRemoteAddr());
        tokens.revoke(AccessInterceptor.token(request));
        return ResponseEntity.ok().header(HttpHeaders.SET_COOKIE, cookie("", Duration.ZERO, request))
                .header(HttpHeaders.CACHE_CONTROL, "no-store").body(Map.of("ok", true));
    }

    @PostMapping("/guest")
    public ResponseEntity<AuthUserVO> guest(HttpServletRequest request) {
        return signedIn(new UserService.SignedIn(AuthUserVO.guest(), null), request, 200);
    }

    @GetMapping("/session")
    public ResponseEntity<?> session(HttpServletRequest request) {
        AuthUserVO user = users.session(tokens.resolve(AccessInterceptor.token(request)));
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(user == null ? NullNode.getInstance() : user);
    }

    @PostMapping("/logout")
    public ResponseEntity<Map<String, Boolean>> logout(HttpServletRequest request) {
        String token = AccessInterceptor.token(request);
        ClientIdentity actor = tokens.resolve(token);
        users.logLogout(actor);
        tokens.revoke(token);
        return ResponseEntity.ok().header(HttpHeaders.SET_COOKIE, cookie("", Duration.ZERO, request))
                .header(HttpHeaders.CACHE_CONTROL, "no-store").body(Map.of("ok", true));
    }

    private ResponseEntity<AuthUserVO> signedIn(UserService.SignedIn identity, HttpServletRequest request, int status) {
        AuthUserVO user = identity.user();
        String token = tokens.issue(user.id(), AccessInterceptor.token(request), identity.passwordVersion());
        return ResponseEntity.status(status).header(HttpHeaders.SET_COOKIE, cookie(token, tokens.ttl(), request))
                .header(HttpHeaders.CACHE_CONTROL, "no-store").body(user);
    }

    private String cookie(String value, Duration ttl, HttpServletRequest request) {
        return ResponseCookie.from(TokenSessionService.COOKIE, value).httpOnly(true).path("/").sameSite("Lax")
                .secure(secureCookie || request.isSecure()).maxAge(ttl).build().toString();
    }
}
