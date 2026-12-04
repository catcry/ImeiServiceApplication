package com.catcry.imei.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class TokenService {

    private record TokenInfo(String username, Instant expiresAt) {}

    private final Map<String, TokenInfo> tokens = new ConcurrentHashMap<>();
    private final SecureRandom random = new SecureRandom();

    @Value("${imei.auth.token-ttl-seconds}")
    private long ttlSeconds;

    public long getTtlSeconds() {
        return ttlSeconds;
    }

    public String issue(String username) {
        purgeExpired();
        byte[] bytes = new byte[64];
        random.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        tokens.put(token, new TokenInfo(username, Instant.now().plusSeconds(ttlSeconds)));
        return token;
    }

    /** Returns the username if the token is valid and not expired, otherwise null. */
    public String validate(String token) {
        if (token == null || token.isBlank()) {
            return null;
        }
        String key = token.trim();
        TokenInfo info = tokens.get(key);
        if (info == null) {
            return null;
        }
        if (Instant.now().isAfter(info.expiresAt())) {
            tokens.remove(key);
            return null;
        }
        return info.username();
    }

    private void purgeExpired() {
        Instant now = Instant.now();
        tokens.values().removeIf(t -> now.isAfter(t.expiresAt()));
    }
}
