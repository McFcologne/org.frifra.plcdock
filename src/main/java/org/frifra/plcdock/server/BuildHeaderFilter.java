package org.frifra.plcdock.server;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.info.BuildProperties;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Names the build on every answer of the internal API ({@code X-PlcDock-Build}, the same version the status
 * already shows plus the build time). A page that stays open while the container is replaced sees the value change
 * and reloads itself. It runs before the security filters, so it is also on an answer that refuses the caller.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
final class BuildHeaderFilter extends OncePerRequestFilter {
    static final String HEADER = "X-PlcDock-Build";
    private final String build;

    BuildHeaderFilter(ObjectProvider<BuildProperties> properties) {
        BuildProperties info = properties.getIfAvailable();
        this.build = info == null ? "development" : info.getVersion() + (info.getTime() == null ? "" : "+" + info.getTime().toEpochMilli());
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith("/internal/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        response.setHeader(HEADER, build);
        chain.doFilter(request, response);
    }
}
