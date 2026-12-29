package com.catcry.imei.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Serves /api/v1/auth/** only on imei.auth.port and everything else only on server.port.
 * A path on the wrong port gets a plain 404, as if it did not exist there.
 * Runs right after ApiAuditFilter and before the rate limit, so a wrong-port call does not use up the limit.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
public class PortRoutingFilter extends OncePerRequestFilter {

    private static final String AUTH_PREFIX = "/api/v1/auth/";

    private final PortConfig ports;

    public PortRoutingFilter(PortConfig ports) {
        this.ports = ports;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !ports.separatePorts();
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        // getLocalPort() is the port the connection arrived on; it is not changed by X-Forwarded-* headers.
        boolean authPath = req.getRequestURI().startsWith(AUTH_PREFIX);
        int expected = authPath ? ports.authPort() : ports.appPort();
        if (req.getLocalPort() != expected) {
            res.sendError(HttpServletResponse.SC_NOT_FOUND);
            return;
        }
        chain.doFilter(req, res);
    }
}
