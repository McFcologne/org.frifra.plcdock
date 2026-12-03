package org.frifra.plcdock.server;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/** Remembers the caller's address for the live log: the peer, plus the X-Forwarded-For chain if one was sent. */
@Component
final class SourceFilter extends OncePerRequestFilter {
    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String forwarded = request.getHeader("X-Forwarded-For");
        String peer = request.getRemoteAddr();
        if (forwarded != null && forwarded.length() > 100) {
            forwarded = forwarded.substring(0, 100);
        }
        ActivityLog.SOURCE.set(forwarded == null || forwarded.isBlank() ? peer : forwarded.strip() + " via " + peer);
        try {
            chain.doFilter(request, response);
        } finally {
            ActivityLog.SOURCE.remove();
        }
    }
}
