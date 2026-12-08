package org.frifra.plcdock.server;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Remembers the caller's address for the live log: the peer, plus the X-Forwarded-For chain or X-Real-IP if one
 * was sent, the peer itself is a whitelisted reverse proxy, and the option to trust that is switched on. Without
 * that, a direct client could fake either header to show up in the log as someone else.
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
