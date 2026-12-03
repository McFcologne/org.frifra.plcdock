package org.frifra.plcdock.server;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.www.BasicAuthenticationEntryPoint;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Spring Security setup. The administrator logs in with a form (session cookie, CSRF token in the
 * {@code XSRF-TOKEN} cookie and the {@code X-XSRF-TOKEN} header). API clients may use HTTP Basic with the same
 * account; requests carrying a Basic header are exempt from CSRF checks. Without administrator the setup
 * ({@code /internal/**}) is open on 127.0.0.1 only and the API is open.
 */
@Configuration
@EnableWebSecurity
class SecurityConfig {
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger("plcdock.security");
    private static final String API_PATH = "(/[^/]+)?/(easy\\.cmd|api/v1(/.*)?)";

    /**
     * The setup and its tools below /internal/ need the administrator. The API of a PLC named "internal" lives below the
     * same prefix (/internal/api/v1, /internal/easy.cmd): it follows the API rule, not this one.
     */
    static boolean managementPath(String path) {
        return path.startsWith("/internal/") && !path.equals("/internal/session") && !path.matches(API_PATH);
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }

    @Bean
    UserDetailsService administrator(AccessControl access) {
        return name -> {
            if (access.adminConfigured() && access.user().equals(name)) {
                return User.withUsername(access.user()).password(access.passwordHash()).roles("ADMIN").build();
            }
            if (access.apiUserConfigured() && access.apiUser().equals(name)) {
                return User.withUsername(name).password(access.apiPasswordHash()).roles("API").build();
            }
            throw new UsernameNotFoundException("Unknown user");
        };
    }

    @Bean
    SecurityFilterChain chain(HttpSecurity http, AccessControl access, AdapterRegistry registry,
                              PersistentLogin remember) throws Exception {
        RequestMatcher management = request -> managementPath(request.getRequestURI());
        // With an administrator every page except the login page needs a login
        RequestMatcher protectedPage = request -> {
            String path = request.getRequestURI();
            return (path.equals("/") && request.getQueryString() == null) || ((path.endsWith(".html") && !path.equals("/login.html")) || path.equals("/README.md") || path.equals("/README.de.md")
                    || java.util.Set.of("/LICENSE", "/THIRD_PARTY_NOTICES.md", "/SECURITY.md", "/CONTRIBUTING.md", "/TRADEMARKS.md", "/AGENTS.md", "/Dockerfile", "/compose.yaml", "/tools/e60dump.py", "/tools/wire-proxy.cjs", "/examples/e60/README.md").contains(path) || path.startsWith("/legal/") || path.startsWith("/docs/manual/") || path.equals("/docs/reference/E60-FORMAT.md")
                    || (path.startsWith("/examples/e60/") && path.endsWith(".e60")));
        };
        RequestMatcher api = request -> request.getRequestURI().matches(API_PATH)
                || (request.getRequestURI().equals("/") && request.getQueryString() != null);

        BasicAuthenticationEntryPoint challenge = new BasicAuthenticationEntryPoint();
        challenge.setRealmName("PlcDock");
        // The console calls with X-Requested-With and handles 401 itself, so no browser password dialog opens
        AuthenticationEntryPoint entryPoint = (request, response, failure) -> {
            if (request.getHeader("Authorization") != null) {
                LOG.warn("Rejected credentials for {} from {}", request.getRequestURI(), request.getRemoteAddr());
            }
            if (request.getHeader("X-Requested-With") != null) {
                response.sendError(HttpServletResponse.SC_UNAUTHORIZED);
            } else {
                challenge.commence(request, response, failure);
            }
        };

        // After the login: the page that was requested, otherwise the console; the setup only while no PLC is set up
        var afterLogin = new org.springframework.security.web.authentication.SavedRequestAwareAuthenticationSuccessHandler() {
            @Override
            protected String determineTargetUrl(jakarta.servlet.http.HttpServletRequest request,
                                                jakarta.servlet.http.HttpServletResponse response) {
                boolean configured = registry.listConfigured().stream().anyMatch(info -> !info.host().isEmpty());
                return configured ? "/index.html" : "/settings.html";
            }
        };

        http.csrf(csrf -> csrf.csrfTokenRepository(CookieCsrfTokenRepository.withHttpOnlyFalse())
                        .csrfTokenRequestHandler(new CsrfTokenRequestAttributeHandler())
                        .ignoringRequestMatchers(request -> {
                            String header = request.getHeader("Authorization");
                            if (header != null && header.regionMatches(true, 0, "Basic ", 0, 6)) {
                                return true;
                            }
                            // API clients without a session cookie (curl, scripts): CSRF needs a browser session
                            boolean session = request.getCookies() != null && java.util.Arrays.stream(request.getCookies())
                                    .anyMatch(cookie -> cookie.getName().equals("JSESSIONID"));
                            return api.matches(request) && !session;
                        }))
                .addFilterAfter(new CsrfCookieFilter(), CsrfFilter.class)
                .authorizeHttpRequests(rules -> rules
                        .requestMatchers(management).access((authentication, context) -> new AuthorizationDecision(
                                access.adminConfigured()
                                        ? isAdmin(authentication.get())
                                        : fromLocalhost(context.getRequest())))
                        .requestMatchers(api).access((authentication, context) -> {
                            boolean console = fromConsole(context.getRequest(), authentication.get(), access);
                            return new AuthorizationDecision(console || (access.ipAllowed(context.getRequest())
                                    && (!access.apiAuth() || isAdmin(authentication.get())
                                            || hasRole(authentication.get(), "ROLE_API"))));
                        })
                        .requestMatchers(protectedPage).access((authentication, context) -> new AuthorizationDecision(
                                !access.adminConfigured() || isAdmin(authentication.get())))
                        .anyRequest().permitAll())
                .formLogin(form -> form.loginPage("/login.html").loginProcessingUrl("/login")
                        
                        .successHandler((request, response, authentication) -> {
                            LOG.info("Login '{}' from {}", authentication.getName(), request.getRemoteAddr());
                            afterLogin.onAuthenticationSuccess(request, response, authentication);
                        })
                        .failureHandler((request, response, failure) -> {
                            LOG.warn("Failed login '{}' from {}", request.getParameter("username"),
                                    request.getRemoteAddr());
                            try {
                                Thread.sleep(400); // slows down guessing
                            } catch (InterruptedException interrupted) {
                                Thread.currentThread().interrupt();
                            }
                            response.sendRedirect("/login.html?error");
                        }))
                .rememberMe(me -> me.key(PersistentLogin.KEY).rememberMeServices(remember))
                .addFilterAfter(remember.renewalFilter(),
                        org.springframework.security.web.authentication.rememberme.RememberMeAuthenticationFilter.class)
                .logout(logout -> logout.logoutUrl("/logout").logoutSuccessUrl("/login.html?logout"))
                .httpBasic(basic -> basic.authenticationEntryPoint(entryPoint))
                .exceptionHandling(handling -> handling.accessDeniedHandler((request, response, denied) -> {
                            LOG.warn("Access denied: {} {} from {} (X-Forwarded-For: {})", request.getMethod(),
                                    request.getRequestURI(), request.getRemoteAddr(),
                                    request.getHeader("X-Forwarded-For"));
                            response.sendError(HttpServletResponse.SC_FORBIDDEN);
                        }).defaultAuthenticationEntryPointFor(entryPoint,
                        request -> management.matches(request) || api.matches(request)))
                .headers(Customizer.withDefaults());
        return http.build();
    }

    private static boolean isAdmin(Authentication authentication) {
        return hasRole(authentication, "ROLE_ADMIN");
    }

    private static boolean hasRole(Authentication authentication, String role) {
        return authentication != null && !(authentication instanceof AnonymousAuthenticationToken)
                && authentication.isAuthenticated()
                && authentication.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals(role));
    }

    /**
     * Call from the console page: it sends X-Requested-With and is either signed in as administrator (session,
     * no Basic header) or, without administrator, runs on this computer. The IP whitelist does not apply to it.
     */
    private static boolean fromConsole(HttpServletRequest request, Authentication authentication,
                                       AccessControl access) {
        if (request.getHeader("X-Requested-With") == null || request.getHeader("Authorization") != null) {
            return false;
        }
        return access.adminConfigured() ? isAdmin(authentication) : fromLocalhost(request);
    }

    /** Loopback caller addressing the server as 127.0.0.1, localhost or [::1] on its own port. */
    private static boolean fromLocalhost(HttpServletRequest request) {
        try {
            if (!java.net.InetAddress.getByName(request.getRemoteAddr()).isLoopbackAddress()) {
                return false;
            }
        } catch (java.net.UnknownHostException invalid) {
            return false;
        }
        String host = request.getHeader("Host");
        int colon = host == null ? -1 : host.lastIndexOf(':');
        if (colon < 0 || !host.substring(colon + 1).equals(String.valueOf(request.getLocalPort()))) {
            return false;
        }
        String name = host.substring(0, colon);
        return name.equals("127.0.0.1") || name.equals("localhost") || name.equals("[::1]");
    }

    /** Makes sure the XSRF-TOKEN cookie is sent with every response so the pages can echo it. */
    private static final class CsrfCookieFilter extends OncePerRequestFilter {
        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            CsrfToken token = (CsrfToken) request.getAttribute(CsrfToken.class.getName());
            if (token != null) {
                token.getToken();
            }
            chain.doFilter(request, response);
        }
    }
}
