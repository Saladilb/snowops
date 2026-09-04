package com.snowops.security;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;

class DriverRequestGuardFilterTest {
    private final DriverRequestGuardFilter filter = new DriverRequestGuardFilter();

    @Test
    void rejectsMutatingDriverRequestWithoutGuardHeader() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/driver/session/gps");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getContentAsString()).contains("DRIVER_REQUEST_GUARD_REQUIRED");
        assertThat(chain.getRequest()).isNull();
    }

    @Test
    void acceptsMutatingDriverRequestWithGuardHeader() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/driver/session/gps");
        request.addHeader(DriverRequestGuardFilter.HEADER, "1");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(chain.getRequest()).isSameAs(request);
    }
    @Test
    void guardStillAppliesWhenApplicationUsesAContextPath() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/snowops/api/driver/session/start");
        request.setContextPath("/snowops");
        request.setServletPath("/api/driver/session/start");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, new MockFilterChain());

        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getHeader("Cache-Control")).isEqualTo("no-store");
    }

    @Test
    void safeDriverResponsesAreMarkedNoStoreWithoutGuardHeader() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/driver/session");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getHeader("Cache-Control")).isEqualTo("no-store");
        assertThat(response.getHeader("Pragma")).isEqualTo("no-cache");
        assertThat(chain.getRequest()).isSameAs(request);
    }

}
