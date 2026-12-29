package com.catcry.imei.controller;

import com.catcry.imei.service.TokenService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private final TokenService tokenService;
    private final String username;
    private final String password;
    private final long tokenTtlSeconds;

    public AuthController(TokenService tokenService,
                          @Value("${imei.auth.username}") String username,
                          @Value("${imei.auth.password}") String password,
                          @Value("${imei.auth.token-ttl-seconds}") long tokenTtlSeconds) {
        this.tokenService = tokenService;
        this.username = username;
        this.password = password;
        this.tokenTtlSeconds = tokenTtlSeconds;
    }

    @PostMapping("/token")
    public ResponseEntity<Map<String, Object>> token(
            @RequestHeader(value = "username", required = false) String user,
            @RequestHeader(value = "password", required = false) String pass) {

        if (user == null || pass == null
                || !safeEquals(username, user)
                || !safeEquals(password, pass)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .header(HttpHeaders.CACHE_CONTROL, "no-store")
                    .body(Map.of("result", Map.of(
                            "statusCode", 401,
                            "status", "UNAUTHORIZED",
                            "message", "Invalid or missing credentials.")));
        }

        String token = tokenService.issue(user);
        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(Map.of("accessToken", token,
                        "tokenType", "Bearer",
                        "expiresIn", tokenTtlSeconds));
    }

    private boolean safeEquals(String expected, String actual) {
        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                actual.getBytes(StandardCharsets.UTF_8));
    }
}
