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
        String resolved = trustedProxy(peer) ? forwardedBy(request) : null;
        ActivityLog.SOURCE.set(resolved == null ? peer : resolved + " via " + peer);
        // the web console names itself, so its own lines can be told apart in the shared log
        String console = request.getHeader("X-Console-Client");
        if (console != null && console.matches("[A-Za-z0-9-]{1,40}")) {
            ActivityLog.CLIENT.set(console);
        }
        try {
            chain.doFilter(request, response);
        } finally {
            ActivityLog.SOURCE.remove();
            ActivityLog.CLIENT.remove();
        }
    }

    /**
     * Only trusts X-Forwarded-For/X-Real-IP when the option is switched on and the peer itself is on the
     * IP whitelist (a reverse proxy); an empty whitelist trusts none. Off by default.
     */
    private boolean trustedProxy(String peer) {
        if (!accessControl.trustForwardedFor()) {
            return false;
        }
        var allowed = accessControl.allowedIps();
        if (allowed.isEmpty()) {
            return false;
        }
        try {
            return AccessControl.matches(allowed, java.net.InetAddress.getByName(peer));
        } catch (java.net.UnknownHostException invalid) {
            return false;
        }
    }

    private static String forwardedBy(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            String first = forwarded.split(",")[0].strip();
            return first.length() > 100 ? first.substring(0, 100) : first;
        }
        String realIp = request.getHeader("X-Real-IP");
        return realIp != null && !realIp.isBlank() ? realIp.strip() : null;
    }
}
