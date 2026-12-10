package org.frifra.plcdock.server;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SourceFilterTest {
    @Test
    void onlyNonLegacyGetRequestsCanBeSilent() {
        var read = new MockHttpServletRequest("GET", "/internal/history");
        var legacyRead = new MockHttpServletRequest("GET", "/easy.cmd");
        var legacyWrite = new MockHttpServletRequest("GET", "/cellar/easy.cmd");
        var restWrite = new MockHttpServletRequest("POST", "/api/v1/device/1/start");
        assertTrue(SourceFilter.backgroundRead(read));
        assertFalse(SourceFilter.backgroundRead(legacyRead));
        assertFalse(SourceFilter.backgroundRead(legacyWrite));
        assertFalse(SourceFilter.backgroundRead(restWrite));
    }

    @Test
    void theRootPathIsLegacyTooWhenItCarriesACommand() {
        var plainRoot = new MockHttpServletRequest("GET", "/");
        var blankQueryRoot = new MockHttpServletRequest("GET", "/");
        blankQueryRoot.setQueryString("");
        var rootCommand = new MockHttpServletRequest("GET", "/");
        rootCommand.setQueryString("set=1,1");
        assertTrue(SourceFilter.backgroundRead(plainRoot));
        assertTrue(SourceFilter.backgroundRead(blankQueryRoot));
        assertFalse(SourceFilter.backgroundRead(rootCommand));
    }
}
