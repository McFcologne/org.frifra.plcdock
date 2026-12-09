package org.frifra.plcdock.server;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Remembers the caller's address for the live log: the peer, or its X-Forwarded-For/X-Real-IP address if one was
 * sent and both the peer and that forwarded address are on the API whitelist. Without the forwarded address also
 * being whitelisted, a direct client could fake either header to show up in the log as someone else.
 */
@Component
final class SourceFilter extends OncePerRequestFilter {
    private final AccessControl accessControl;

    SourceFilter(AccessControl accessControl) {
        this.accessControl = accessControl;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String peer = request.getRemoteAddr();
        String resolved = accessControl.effectiveAddress(request);
        ActivityLog.SOURCE.set(resolved.equals(peer) ? peer : resolved + " via " + peer);
        try {
            chain.doFilter(request, response);
        } finally {
            ActivityLog.SOURCE.remove();
        }
    }
}
