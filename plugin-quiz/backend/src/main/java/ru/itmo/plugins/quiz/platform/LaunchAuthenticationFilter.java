package ru.itmo.plugins.quiz.platform;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;
import ru.itmo.plugins.quiz.web.Problems;

/** Only authenticates activation-scoped API requests; endpoint authorization remains explicit. */
public final class LaunchAuthenticationFilter extends OncePerRequestFilter {
  private static final Pattern PATH =
      Pattern.compile("^/api/v1/activations/([0-9a-fA-F-]{36})(?:/.*)?$");
  private final MeetContextClient meet;
  private final ActivationService activations;
  private final ru.itmo.plugins.quiz.runtime.SingletonFence fence;
    // Keep at least half the64 authority slots available to reads/SSE during answer bursts.
    // Admission conveys no permission: every admitted request still verifies current access.
    private final java.util.concurrent.Semaphore writes =
      new java.util.concurrent.Semaphore(32, true);

  public LaunchAuthenticationFilter(
      MeetContextClient meet,
      ActivationService activations,
      ru.itmo.plugins.quiz.runtime.SingletonFence fence) {
    this.meet = meet;
    this.activations = activations;
    this.fence = fence;
  }

  @Override
  protected boolean shouldNotFilter(HttpServletRequest request) {
    return !request.getRequestURI().startsWith("/api/v1/activations/");
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws IOException, ServletException {
    var binding = PATH.matcher(request.getRequestURI());
    String header = request.getHeader("Authorization");
    String requestId = (String) request.getAttribute("correlationId");
    if (requestId == null) {
      requestId = UUID.randomUUID().toString();
      request.setAttribute("correlationId", requestId);
    }
    response.setHeader("Cache-Control", "no-store");
    if (!binding.matches()
        || header == null
        || !header.matches("Bearer [A-Za-z0-9_-]{43}")
        || java.util.Collections.list(request.getHeaders("Authorization")).size() != 1) {
      Problems.write(response, 401, "AUTHENTICATION_REQUIRED", requestId);
      return;
    }
    boolean acquired = false;
    try {
      if (!"GET".equals(request.getMethod())) {
        acquired = writes.tryAcquire(5, java.util.concurrent.TimeUnit.SECONDS);
        if (!acquired) {
          Problems.write(response, 503, "HOST_UNAVAILABLE", requestId);
          return;
        }
      }
      if (!fence.isRunning()) {
        Problems.write(response, 503, "RUNTIME_UNAVAILABLE", requestId);
        return;
      }
            // Hold through the DB operation too: instant authority responses must not flood the SQL pool.
            authenticateAndFilter(request, response, chain, header, binding.group(1), requestId);
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      Problems.write(response, 503, "HOST_UNAVAILABLE", requestId);
      return;
    } finally {
      if (acquired) writes.release();
    }
  }

  private void authenticateAndFilter(
      HttpServletRequest request,
      HttpServletResponse response,
      FilterChain chain,
      String header,
      String activationId,
      String requestId)
      throws IOException, ServletException {
    LaunchPrincipal principal;
    try {
      principal = meet.verify(header.substring(7), UUID.fromString(activationId));
      activations.authorize(principal);
    } catch (MeetContextClient.VerificationFailure failure) {
      String code =
          switch (failure.status()) {
            case 401 -> "INVALID_GRANT";
            case 403 -> "ACCESS_DENIED";
            case 404 -> "BINDING_NOT_FOUND";
            default -> "HOST_UNAVAILABLE";
          };
      Problems.write(
          response, failure.status(), failure.code() == null ? code : failure.code(), requestId);
      return;
    } catch (IllegalArgumentException failure) {
      Problems.write(response, 401, "INVALID_GRANT", requestId);
      return;
    } catch (ActivationService.Conflict failure) {
      Problems.write(response, 404, "BINDING_NOT_FOUND", requestId);
      return;
    } catch (org.springframework.dao.DataAccessException unavailable) {
      Problems.write(response, 503, "RUNTIME_UNAVAILABLE", requestId);
      return;
    }
    if (!fence.isRunning()) {
      Problems.write(response, 503, "RUNTIME_UNAVAILABLE", requestId);
      return;
    }
    var context = SecurityContextHolder.createEmptyContext();
    context.setAuthentication(
        UsernamePasswordAuthenticationToken.authenticated(
            principal,
            null,
            principal.permissions().stream().map(SimpleGrantedAuthority::new).toList()));
    SecurityContextHolder.setContext(context);
    try {
      chain.doFilter(request, response);
    } finally {
      SecurityContextHolder.clearContext();
    }
  }
}
