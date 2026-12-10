package org.frifra.plcdock.server;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.info.BuildProperties;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class BuildHeaderFilterTest {
    private static BuildHeaderFilter filter(BuildProperties properties) {
        return new BuildHeaderFilter(new ObjectProvider<>() {
            @Override
            public BuildProperties getObject() {
                return properties;
            }

            @Override
            public BuildProperties getIfAvailable() {
                return properties;
            }
        });
    }

    private static MockHttpServletResponse run(BuildHeaderFilter filter, String uri) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockHttpServletRequest request = new MockHttpServletRequest("GET", uri);
        request.setRequestURI(uri);
        filter.doFilter(request, response, new MockFilterChain());
        return response;
    }

    @Test
    void namesTheBuildOnInternalAnswersOnly() throws Exception {
        Properties values = new Properties();
        values.setProperty("version", "0.6.0");
        values.setProperty("time", "2026-12-10T01:00:00Z");
        BuildHeaderFilter filter = filter(new BuildProperties(values));
        String build = run(filter, "/internal/log").getHeader(BuildHeaderFilter.HEADER);
        assertEquals("0.6.0+" + java.time.Instant.parse("2026-12-10T01:00:00Z").toEpochMilli(), build);
        assertNull(run(filter, "/index.html").getHeader(BuildHeaderFilter.HEADER));
        assertNull(run(filter, "/keller/api/v1/status").getHeader(BuildHeaderFilter.HEADER));
    }

    @Test
    void theHeaderSurvivesAnAnswerThatRefusesTheCaller() throws Exception {
        BuildHeaderFilter filter = filter(null);
        MockHttpServletResponse refused = new MockHttpServletResponse();
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/internal/state");
        request.setRequestURI("/internal/state");
        filter.doFilter(request, refused, (req, res) -> ((jakarta.servlet.http.HttpServletResponse) res).sendError(401));
        assertEquals(401, refused.getStatus());
        assertEquals("development", refused.getHeader(BuildHeaderFilter.HEADER));
        assertEquals(org.springframework.core.Ordered.HIGHEST_PRECEDENCE,
                BuildHeaderFilter.class.getAnnotation(org.springframework.core.annotation.Order.class).value());
    }

    @Test
    void developmentBuildsShareOneName() throws Exception {
        assertEquals("development", run(filter(null), "/internal/state").getHeader(BuildHeaderFilter.HEADER));
    }
}
