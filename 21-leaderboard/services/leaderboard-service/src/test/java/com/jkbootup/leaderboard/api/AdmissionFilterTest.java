package com.jkbootup.leaderboard.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.servlet.ServletException;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class AdmissionFilterTest {
    private final AdmissionFilter filter = new AdmissionFilter(1, new SimpleMeterRegistry());

    private static MockHttpServletRequest get(String path) { return new MockHttpServletRequest("GET", path); }

    @Test
    void whenAllPlacesAreTakenTheNextIsRefusedAtOnceButHealthIsNot() throws Exception {
        MockHttpServletResponse inner = new MockHttpServletResponse(), health = new MockHttpServletResponse(), after = new MockHttpServletResponse();
        filter.doFilter(get("/api/v1/boards"), new MockHttpServletResponse(), (q, r) -> {
            filter.doFilter(get("/api/v1/boards"), inner, (q2, r2) -> { throw new AssertionError("let in"); });
            filter.doFilter(get("/actuator/health"), health, (q2, r2) -> ((MockHttpServletResponse) r2).setStatus(204));
        });
        assertThat(inner.getStatus()).isEqualTo(503);
        assertThat(inner.getHeader("Retry-After")).isEqualTo("1");
        assertThat(inner.getContentAsString()).contains("\"code\":\"busy\"");
        assertThat(health.getStatus()).isEqualTo(204);
        filter.doFilter(get("/api/v1/boards"), after, (q, r) -> ((MockHttpServletResponse) r).setStatus(204));
        assertThat(after.getStatus()).isEqualTo(204);
    }

    @Test
    void aFailedRequestGivesItsPlaceBack() throws Exception {
        for (int i = 0; i < 3; i++)
            assertThatThrownBy(() -> filter.doFilter(get("/api/v1/boards"), new MockHttpServletResponse(), (q, r) -> { throw new ServletException("broken"); }))
                    .isInstanceOf(ServletException.class);
    }
}
