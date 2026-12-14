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
  @Test
  void bodyBudgetCoversContentLengthAndChunkedStreams() throws Exception {
    var fence = org.mockito.Mockito.mock(SingletonFence.class);
    org.mockito.Mockito.when(fence.isRunning()).thenReturn(true);
    var filter = new RequestBoundaryFilter(fence);
    var request = new MockHttpServletRequest("POST", "/api/v1/activations/test/quizzes");
    request.setContent(new byte[(int) RequestBoundaryFilter.BODY_LIMIT + 1]);
    var response = new MockHttpServletResponse();
    filter.doFilter(
        request,
        response,
        (req, res) -> {
          throw new AssertionError("Oversize request reached controller");
        });
    assertThat(response.getStatus()).isEqualTo(413);
    var unknownLength =
        new jakarta.servlet.http.HttpServletRequestWrapper(request) {
          @Override
          public long getContentLengthLong() {
            return -1;
          }

          @Override
          public int getContentLength() {
            return -1;
          }
        };
    assertThatThrownBy(
            () ->
                filter.doFilter(
                    unknownLength,
                    new MockHttpServletResponse(),
                    (req, res) -> req.getInputStream().readAllBytes()))
        .isInstanceOf(RequestBoundaryFilter.BodyLimitExceeded.class);
  }

  @Test
  void unownedFenceRejectsTrafficWithSafeCorrelationAndNoStore() throws Exception {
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
