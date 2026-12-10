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
    private final SingletonFence fence;
    public RequestBoundaryFilter(SingletonFence fence) { this.fence = fence; }

    @Override protected boolean shouldNotFilterAsyncDispatch() { return false; }

    @Override protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
            FilterChain chain) throws ServletException, IOException {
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
            chain.doFilter(request, response);
        }
    }
}
