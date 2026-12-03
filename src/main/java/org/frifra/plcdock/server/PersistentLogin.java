package org.frifra.plcdock.server;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.web.authentication.rememberme.AbstractRememberMeServices;
import org.springframework.security.web.authentication.rememberme.InvalidCookieException;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * "Stay signed in": a browser cookie with a random token (30 days, renewed while the administrator uses PlcDock),
 * independent of the session. Only for the administrator; sign-out and a changed password revoke it.
 */
@Component
final class PersistentLogin extends AbstractRememberMeServices {
    static final String COOKIE = "plcdock-login";
    static final String KEY = "plcdock-browser-login";

    private final LoginTokens tokens;
    private final AccessControl access;

    PersistentLogin(UserDetailsService administrator, AccessControl access, LoginTokens tokens) {
        super(KEY, administrator);
        this.access = access;
        this.tokens = tokens;
        setCookieName(COOKIE);
        setTokenValiditySeconds(LoginTokens.MAX_AGE);
    }

    @Override
    protected void setCookie(String[] values, int maxAge, HttpServletRequest request, HttpServletResponse response) {
        var cookie = new Cookie(COOKIE, encodeCookie(values));
        // Lax, not Strict: a link or shortcut from another app is a cross-site navigation, Strict cookies would not be sent
        cookie.setPath(request.getContextPath().isEmpty() ? "/" : request.getContextPath());
        cookie.setMaxAge(maxAge);
        cookie.setHttpOnly(true);
        cookie.setAttribute("SameSite", "Lax");
        cookie.setSecure(request.isSecure() || "https".equalsIgnoreCase(request.getHeader("X-Forwarded-Proto")));
        response.addCookie(cookie);
    }

    @Override
    protected UserDetails processAutoLoginCookie(String[] values, HttpServletRequest request,
                                                 HttpServletResponse response) {
        try {
            if (values.length != 1 || !tokens.valid(values[0], access.loginIdentity())) {
                throw new InvalidCookieException("Browser sign-in expired or revoked");
            }
            return getUserDetailsService().loadUserByUsername(access.user());
        } catch (IOException failure) {
            throw new InvalidCookieException("Browser sign-in unavailable");
        }
    }

    @Override
    public void loginSuccess(HttpServletRequest request, HttpServletResponse response, Authentication authentication) {
        // Only the administrator, and only when the box was ticked
        if (!rememberMeRequested(request, getParameter()) || !access.adminConfigured()
                || !access.user().equals(authentication.getName())) {
            logout(request, response, authentication);
            return;
        }
        super.loginSuccess(request, response, authentication);
    }

    @Override
    protected void onLoginSuccess(HttpServletRequest request, HttpServletResponse response,
                                  Authentication authentication) {
        try {
            tokens.revoke(raw(request));
            setCookie(new String[] {tokens.issue(access.loginIdentity())}, LoginTokens.MAX_AGE, request, response);
        } catch (IOException failure) {
            cancelCookie(request, response);
            logger.warn("Could not persist browser sign-in");
        }
    }

    @Override
    public void logout(HttpServletRequest request, HttpServletResponse response, Authentication authentication) {
        try {
            tokens.revoke(raw(request));
        } catch (IOException failure) {
            logger.warn("Could not revoke browser sign-in");
        } finally {
            super.logout(request, response, authentication);
        }
    }

    private String raw(HttpServletRequest request) {
        String value = extractRememberMeCookie(request);
        if (value == null) {
            return null;
        }
        try {
            String[] parts = decodeCookie(value);
            return parts.length == 1 ? parts[0] : null;
        } catch (InvalidCookieException invalid) {
            return null;
        }
    }

    /** Keeps the token alive: sends the cookie again (at most once an hour) while the administrator is signed in. */
    OncePerRequestFilter renewalFilter() {
        return new OncePerRequestFilter() {
            @Override
            protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                            FilterChain chain) throws ServletException, IOException {
                Authentication auth = SecurityContextHolder.getContext().getAuthentication();
                if (auth != null && auth.isAuthenticated() && access.adminConfigured()
                        && access.user().equals(auth.getName())) {
                    String token = raw(request);
                    try {
                        if (tokens.renew(token, access.loginIdentity())) {
                            setCookie(new String[] {token}, LoginTokens.MAX_AGE, request, response);
                        }
                    } catch (IOException failure) {
                        logger.warn("Could not renew browser sign-in");
                    }
                }
                chain.doFilter(request, response);
            }
        };
    }
}
