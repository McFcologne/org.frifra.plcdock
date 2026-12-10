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
        // the web console names itself, so its own lines can be told apart in the shared log
        String console = request.getHeader("X-Console-Client");
        if (console != null && console.matches("[A-Za-z0-9-]{1,40}")) {
            ActivityLog.CLIENT.set(console);
        }
        // A caller may mark only safe background reads as silent. Legacy easy.cmd is intentionally excluded because
        // its GET request can change a PLC; a client header must never hide such a command from the history.
        if ("1".equals(request.getHeader("X-Console-Silent")) && backgroundRead(request)) {
            ActivityLog.SILENT.set(true);
        }
        try {
            chain.doFilter(request, response);
        } finally {
            ActivityLog.SOURCE.remove();
            ActivityLog.CLIENT.remove();
            ActivityLog.SILENT.remove();
        }
    }

    /** The root path is the same legacy endpoint as /easy.cmd when it carries a command in its query string;
     * only a bare GET / (no query) is the redirect to index.html, which is as safe as any other background read. */
    static boolean backgroundRead(HttpServletRequest request) {
        if (!"GET".equals(request.getMethod())) {
            return false;
        }
        String uri = request.getRequestURI();
        if (uri.endsWith("/easy.cmd")) {
            return false;
        }
        String query = request.getQueryString();
        boolean rootCommand = uri.equals("/") && query != null && !query.isBlank();
        return !rootCommand;
    }
}
