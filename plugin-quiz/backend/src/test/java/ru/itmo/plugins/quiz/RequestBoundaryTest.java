package ru.itmo.plugins.quiz;

import static org.assertj.core.api.Assertions.*;

import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.springframework.boot.jdbc.autoconfigure.DataSourceProperties;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import ru.itmo.plugins.quiz.runtime.SingletonFence;
import ru.itmo.plugins.quiz.web.RequestBoundaryFilter;

class RequestBoundaryTest {
    @Test void unownedFenceRejectsTrafficWithSafeCorrelationAndNoStore() throws Exception {
        var fence = new SingletonFence(new DataSourceProperties(), null);
        var filter = new RequestBoundaryFilter(fence);
        var request = new MockHttpServletRequest("POST", "/control");
        request.addHeader("X-Correlation-ID", "untrusted-header");
        var response = new MockHttpServletResponse();
        var called = new AtomicBoolean();
        filter.doFilter(request, response, (req, res) -> called.set(true));
        assertThat(called).isFalse();
        assertThat(response.getStatus()).isEqualTo(503);
        assertThat(response.getHeader("Cache-Control")).isEqualTo("no-store");
        assertThat(response.getHeader("X-Correlation-ID")).isNotEqualTo("untrusted-header");
        assertThat(response.getContentAsString()).contains("RUNTIME_UNAVAILABLE", "requestId");
        assertThat(org.slf4j.MDC.get("correlationId")).isNull();
    }
}
