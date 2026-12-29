package com.catcry.imei.audit;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import com.catcry.imei.service.ImeiResponseFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.event.Level;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingResponseWrapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

/**
 * Writes two logs for every call to /api/v1/imei/** and /api/v1/auth/**:
 * <ul>
 *   <li>API_AUDIT: one row per response, always (imei.audit.log.file).</li>
 *   <li>API_REQUEST: the full request body and the response, written at INFO, WARN or ERROR
 *       depending on the outcome; imei.request.log.level decides which rows are kept
 *       (imei.request.log.file).</li>
 * </ul>
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)   // runs first, so it also logs 404, 429 and 401 responses
public class ApiAuditFilter extends OncePerRequestFilter {

    /** Set by the receiver: TRUE if the IMEI list was written to a file. */
    public static final String STORED_ATTRIBUTE = "auditStored";

    private static final Logger audit = LoggerFactory.getLogger("API_AUDIT");
    private static final Logger requestLog = LoggerFactory.getLogger("API_REQUEST");
    private static final int MAX_AUDIT_BODY = 500;
    private static final Pattern SECRET_FIELD =
            Pattern.compile("(\"(?:accessToken|token|password)\"\\s*:\\s*\")[^\"]*(\")");
    private static final Pattern LINE_BREAKS = Pattern.compile("[\\r\\n\\t]+");

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith("/api/v1/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {

        CachedBodyRequest request = new CachedBodyRequest(req);
        ContentCachingResponseWrapper response = new ContentCachingResponseWrapper(res);
        long start = System.currentTimeMillis();
        try {
            chain.doFilter(request, response);
        } finally {
            long ms = System.currentTimeMillis() - start;
            boolean auth = req.getRequestURI().startsWith("/api/v1/auth/");
            String user = auth
                    ? req.getHeader("username")                          // login attempt (never the password)
                    : (String) req.getAttribute("auditUser");           // set by the receiver after auth
            String conversationId = oneLine((String) req.getAttribute("auditConversationId"));
            int status = response.getStatus();
            String result = (String) req.getAttribute(ImeiResponseFactory.RESULT_ATTRIBUTE);
            String responseBody = mask(new String(response.getContentAsByteArray(), StandardCharsets.UTF_8));

            audit.info("ip={} port={} method={} uri={} user={} conversationId={} batch={} status={} result={} ms={} response={}",
                    req.getRemoteAddr(), req.getLocalPort(), req.getMethod(), req.getRequestURI(),
                    oneLine(user), conversationId,
                    oneLine((String) req.getAttribute("auditBatchId")),
                    status, oneLine(result), ms, truncate(responseBody));

            Level level = requestLevel(auth, status, result, (Boolean) req.getAttribute(STORED_ATTRIBUTE));
            if (requestLog.isEnabledForLevel(level)) {
                requestLog.atLevel(level).log(
                        "ip={} port={} method={} uri={} user={} conversationId={} status={} result={} stored={} request={} response={}",
                        req.getRemoteAddr(), req.getLocalPort(), req.getMethod(), req.getRequestURI(),
                        oneLine(user), conversationId, status, oneLine(result),
                        stored(req), mask(new String(request.getBody(), StandardCharsets.UTF_8)), responseBody);
            }

            response.copyBodyToResponse();   // required, or the client gets an empty body
        }
    }

    /**
     * Based on the result, not the HTTP status (received events always get HTTP 200):
     * INFO:  success, login calls, and calls stopped by the token check or the rate limit.
     * WARN:  rejected, but the IMEI list was still stored (invalid controlHeader/header).
     * ERROR: rejected and nothing stored, or a server error.
     */
    static Level requestLevel(boolean auth, int status, String result, Boolean stored) {
        if (auth) return Level.INFO;
        if (result == null) {                       // no result recorded, e.g. 404 on the wrong port
            return status < 400 ? Level.INFO : Level.ERROR;
        }
        switch (result) {
            case "SUCCESS", "TOKEN_INVALID", "RATE_LIMITED", "QUOTA_EXCEEDED":
                return Level.INFO;
            default:
                return Boolean.TRUE.equals(stored) ? Level.WARN : Level.ERROR;
        }
    }

    private static String stored(HttpServletRequest req) {
        Object s = req.getAttribute(STORED_ATTRIBUTE);
        return s == null ? "-" : s.toString();
    }

    /** Hides tokens and passwords, and keeps the entry on one row. */
    private static String mask(String body) {
        return oneLine(SECRET_FIELD.matcher(body).replaceAll("$1***$2"));
    }

    private static String truncate(String body) {
        return body.length() > MAX_AUDIT_BODY ? body.substring(0, MAX_AUDIT_BODY) + "..." : body;
    }

    /** Keeps each entry on a single row, and shows a missing value as '-'. */
    private static String oneLine(String s) {
        if (s == null || s.isEmpty()) return "-";
        return LINE_BREAKS.matcher(s).replaceAll(" ");
    }
}
