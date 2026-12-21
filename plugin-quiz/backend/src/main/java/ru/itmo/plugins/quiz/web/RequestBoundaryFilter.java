package ru.itmo.plugins.quiz.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import ru.itmo.plugins.quiz.runtime.SingletonFence;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public final class RequestBoundaryFilter extends OncePerRequestFilter {
  public static final long BODY_LIMIT = 16L * 1024 * 1024;

  public static final class BodyLimitExceeded extends IOException {}

  private final java.util.concurrent.Semaphore largeBodies = new java.util.concurrent.Semaphore(4);
  private final SingletonFence fence;

  public RequestBoundaryFilter(SingletonFence fence) {
    this.fence = fence;
  }

  @Override
  protected boolean shouldNotFilterAsyncDispatch() {
    return false;
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    String requestId = (String) request.getAttribute("correlationId");
    if (requestId == null) {
      requestId = UUID.randomUUID().toString();
      request.setAttribute("correlationId", requestId);
    }
    response.setHeader("X-Correlation-ID", requestId);
    response.setHeader("Cache-Control", "no-store");
    try (var ignored = MDC.putCloseable("correlationId", requestId)) {
      if (!fence.isRunning() && !request.getRequestURI().startsWith("/actuator/health")) {
        Problems.write(response, 503, "RUNTIME_UNAVAILABLE", requestId);
        return;
      }
      if (request.getContentLengthLong() > BODY_LIMIT) {
        Problems.write(response, 413, "PAYLOAD_TOO_LARGE", requestId);
        return;
      }
      boolean large =
          ("POST".equals(request.getMethod()) || "PUT".equals(request.getMethod()))
              && (request.getContentLengthLong() < 0 || request.getContentLengthLong() > 1048576);
      if (large && !largeBodies.tryAcquire()) {
        Problems.write(response, 503, "BODY_CAPACITY", requestId);
        return;
      }
      var bounded =
          new jakarta.servlet.http.HttpServletRequestWrapper(request) {
            private jakarta.servlet.ServletInputStream input;

            @Override
            public jakarta.servlet.ServletInputStream getInputStream() throws IOException {
              if (input == null) {
                var original = super.getInputStream();
                input =
                    new jakarta.servlet.ServletInputStream() {
                      long count;

                      @Override
                      public int read() throws IOException {
                        int value = original.read();
                        if (value >= 0 && ++count > BODY_LIMIT) throw new BodyLimitExceeded();
                        return value;
                      }

                      @Override
                      public int read(byte[] bytes, int offset, int length) throws IOException {
                        if (count > BODY_LIMIT) throw new BodyLimitExceeded();
                        int size =
                            original.read(
                                bytes, offset, (int) Math.min(length, BODY_LIMIT - count + 1));
                        if (size > 0 && (count += size) > BODY_LIMIT) throw new BodyLimitExceeded();
                        return size;
                      }

                      @Override
                      public boolean isFinished() {
                        return original.isFinished();
                      }

                      @Override
                      public boolean isReady() {
                        return original.isReady();
                      }

                      @Override
                      public void setReadListener(jakarta.servlet.ReadListener listener) {
                        original.setReadListener(listener);
                      }
                    };
              }
              return input;
            }

            @Override
            public java.io.BufferedReader getReader() throws IOException {
              return new java.io.BufferedReader(
                  new java.io.InputStreamReader(
                      getInputStream(), java.nio.charset.StandardCharsets.UTF_8));
            }
          };
      try {
        chain.doFilter(bounded, response);
      } finally {
        if (large) largeBodies.release();
      }
    }
  }
}
