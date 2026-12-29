package com.catcry.imei.ratelimit;

import com.catcry.imei.service.ImeiResponseFactory;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.concurrent.ConcurrentHashMap;

import static com.catcry.imei.dto.response.ResponseStatus.RATE_LIMITED;

/**
 * Per-IP rate limit (ICD v1.3, section 4.4). Runs before authentication and before the body is read,
 * so a 429 on /imei/receive carries no conversationId ("429 - - RATE_LIMITED").
 */
@Component
public class RateLimitFilter extends OncePerRequestFilter {

    private static final String IMEI_PREFIX = "/api/v1/imei/";
    // Must match the mapping in AuthController
    private static final String TOKEN_PATH = "/api/v1/auth/token";

    private final long imeiMinIntervalMs;
    private final long tokenMinIntervalMs;
    private final ImeiResponseFactory responseFactory;
    private final ConcurrentHashMap<String, Long> lastSeen = new ConcurrentHashMap<>();

    public RateLimitFilter(
            @Value("${imei.ratelimit.min-interval-ms}") long imeiMinIntervalMs,
            @Value("${imei.ratelimit.token.min-interval-ms}") long tokenMinIntervalMs,
            ImeiResponseFactory responseFactory) {
        this.imeiMinIntervalMs = imeiMinIntervalMs;
        this.tokenMinIntervalMs = tokenMinIntervalMs;
        this.responseFactory = responseFactory;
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

        long waitMs = tryAcquire(key, System.currentTimeMillis(), minIntervalMs);
        if (waitMs > 0) {
            long retryAfter = Math.max(1, (waitMs + 999) / 1000);   // rounded up to whole seconds
            req.setAttribute(ImeiResponseFactory.RESULT_ATTRIBUTE, RATE_LIMITED.name());
            res.setStatus(429);
            res.setHeader("Retry-After", String.valueOf(retryAfter));
            res.setContentType("application/json");
            res.setCharacterEncoding("UTF-8");
            if (isToken) {
                // The login endpoint keeps its own response format (ICD v1.3, section 4.2)
                res.getWriter().write("{\"result\":{\"statusCode\":429,\"status\":\"RATE_LIMITED\","
                        + "\"message\":\"Too many requests. Retry after " + retryAfter + " seconds.\","
                        + "\"retryAfterSeconds\":" + retryAfter + "}}");
            } else {
                res.getWriter().write(responseFactory.json(RATE_LIMITED, null));
            }
            return;
        }
        chain.doFilter(req, res);
    }

    /** Returns 0 if the request is allowed, otherwise the milliseconds left until the next allowed request. */
    private long tryAcquire(String key, long now, long minIntervalMs) {
        final long[] wait = {0};
        lastSeen.compute(key, (k, last) -> {
            if (last == null || now - last >= minIntervalMs) {
                return now;
            }
            wait[0] = minIntervalMs - (now - last);
            return last;
        });
        return wait[0];
    }
}
