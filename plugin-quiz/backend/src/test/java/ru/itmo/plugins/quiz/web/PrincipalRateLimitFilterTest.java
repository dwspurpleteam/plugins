package ru.itmo.plugins.quiz.web;

import static org.junit.jupiter.api.Assertions.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import ru.itmo.plugins.quiz.platform.LaunchPrincipal;

class PrincipalRateLimitFilterTest {
  @Test
  void trustedSubjectSurvivesTokenDeviceAndSpoofedRoleChangesWithBoundedRefill() throws Exception {
    var metrics = new io.micrometer.core.instrument.simple.SimpleMeterRegistry();
    var clock = new AtomicLong();
    try (var filter = new PrincipalRateLimitFilter(metrics, clock::get)) {
      UUID activation = UUID.randomUUID();
      var principal =
          new LaunchPrincipal(
              activation,
              "call",
              "room",
              "subject",
              "quiz",
              "device",
              "speaker",
              List.of("quiz:read"),
              Instant.now().plusSeconds(120),
              true);
      for (int n = 0; n < 8; n++) assertEquals(200, request(filter, principal, "GET"));
      assertEquals(429, request(filter, principal, "GET"));
      clock.set(1_000_000_000L);
      var rejoined =
          new LaunchPrincipal(
              activation,
              "call",
              "room",
              "subject",
              "quiz",
              "another-device",
              "speaker",
              principal.permissions(),
              principal.expiresAt(),
              true);
      for (int n = 0; n < 4; n++) assertEquals(200, request(filter, rejoined, "GET"));
      assertEquals(429, request(filter, rejoined, "GET"));
      assertEquals(200, request(filter, rejoined, "POST"));
      var other =
          new LaunchPrincipal(
              activation,
              "call",
              "room",
              "other",
              "quiz",
              "device",
              "speaker",
              principal.permissions(),
              principal.expiresAt(),
              true);
      assertEquals(200, request(filter, other, "GET"));
      clock.set(java.util.concurrent.TimeUnit.MINUTES.toNanos(6));
      assertEquals(200, request(filter, principal, "GET"));
    } finally {
      metrics.close();
      SecurityContextHolder.clearContext();
    }
  }

  private static int request(
      PrincipalRateLimitFilter filter, LaunchPrincipal principal, String method) throws Exception {
    var auth = UsernamePasswordAuthenticationToken.authenticated(principal, null, List.of());
    SecurityContextHolder.getContext().setAuthentication(auth);
    var request =
        new MockHttpServletRequest(
            method, "/api/v1/activations/" + principal.activationId() + "/state");
    request.addHeader("role", "moderator");
    request.addHeader("subjectId", "forged");
    request.setAttribute("correlationId", UUID.randomUUID().toString());
    var response = new MockHttpServletResponse();
    filter.doFilter(request, response, (req, res) -> {});
    return response.getStatus();
  }
}
