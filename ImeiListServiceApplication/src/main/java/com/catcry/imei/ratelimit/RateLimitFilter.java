package com.catcry.imei.ratelimit;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import java.io.IOException;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Value;

@Component
public class RateLimitFilter extends OncePerRequestFilter {

    private static final String IMEI_PREFIX = "/api/v1/imei/";
    // Must match the mapping in AuthController
    private static final String TOKEN_PATH = "/api/v1/auth/token";

    private final long imeiMinIntervalMs;
    private final long tokenMinIntervalMs;
    private final ConcurrentHashMap<String, Long> lastSeen = new ConcurrentHashMap<>();

    public RateLimitFilter(
            @Value("${imei.ratelimit.min-interval-ms}") long imeiMinIntervalMs,
            @Value("${imei.ratelimit.token.min-interval-ms}") long tokenMinIntervalMs) {
        this.imeiMinIntervalMs = imeiMinIntervalMs;
        this.tokenMinIntervalMs = tokenMinIntervalMs;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String uri = request.getRequestURI();
        return !(uri.startsWith(IMEI_PREFIX) || uri.equals(TOKEN_PATH));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {

        boolean isToken = req.getRequestURI().equals(TOKEN_PATH);
        long minIntervalMs = isToken ? tokenMinIntervalMs : imeiMinIntervalMs;
        String key = (isToken ? "token:" : "imei:") + req.getRemoteAddr();
        long now = System.currentTimeMillis();

        boolean allowed = tryAcquire(key, now, minIntervalMs);
        if (!allowed) {
            res.setStatus(429);
            res.setHeader("Retry-After", String.valueOf(Math.max(1, minIntervalMs / 1000)));
            res.setContentType("application/json");
            res.getWriter().write("{\"status\":\"RATE_LIMITED\",\"message\":\"Too many requests\"}");
            return;
        }
        chain.doFilter(req, res);
    }

    private boolean tryAcquire(String key, long now, long minIntervalMs) {
        final boolean[] ok = {false};
        lastSeen.compute(key, (k, last) -> {
            if (last == null || now - last >= minIntervalMs) {
                ok[0] = true;
                return now;
            }
            return last;
        });
        return ok[0];
    }
}
