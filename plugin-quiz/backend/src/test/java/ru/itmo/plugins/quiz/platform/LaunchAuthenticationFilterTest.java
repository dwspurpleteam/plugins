package ru.itmo.plugins.quiz.platform;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

class LaunchAuthenticationFilterTest {
  static final UUID ID = UUID.randomUUID();
  static final String PATH = "/api/v1/activations/" + ID + "/probe";

  @RestController
  static class Probe {
    @GetMapping("/api/v1/activations/{id}/probe")
    Object probe() {
      var auth = SecurityContextHolder.getContext().getAuthentication();
      assertNull(auth.getCredentials());
      return auth.getAuthorities().stream().map(a -> a.getAuthority()).toList();
    }
  }

  @Test
  void verifiesEveryRequestAndNeverTrustsClientRolesOrRetainsCredentials() throws Exception {
    var client = mock(MeetContextClient.class);
    var moderator =
        new LaunchPrincipal(
            ID,
            "call",
            "room",
            "subject",
            "quiz",
            "participant",
            "moderator",
            List.of("quiz:read", "quiz:manage"),
            Instant.now().plusSeconds(120),
            true);
    var speaker =
        new LaunchPrincipal(
            ID,
            "call",
            "room",
            "subject",
            "quiz",
            "participant",
            "speaker",
            List.of("quiz:read"),
            Instant.now().plusSeconds(120),
            true);
    when(client.verify("a".repeat(43), ID)).thenReturn(moderator, speaker);
    var activations = mock(ActivationService.class);
    var mvc =
        MockMvcBuilders.standaloneSetup(new Probe())
            .addFilters(new LaunchAuthenticationFilter(client, activations, fence()))
            .build();
    mvc.perform(get(PATH).header("Authorization", "Bearer " + "a".repeat(43)))
        .andExpect(status().isOk())
        .andExpect(content().string("[\"quiz:read\",\"quiz:manage\"]"));
    mvc.perform(
            get(PATH)
                .header("Authorization", "Bearer " + "a".repeat(43))
                .header("role", "moderator"))
        .andExpect(status().isOk())
        .andExpect(content().string("[\"quiz:read\"]"));
    verify(client, times(2)).verify("a".repeat(43), ID);
    assertNull(SecurityContextHolder.getContext().getAuthentication());
    mvc.perform(get(PATH + "?accessToken=" + "a".repeat(43))).andExpect(status().isUnauthorized());
    for (int status : new int[] {401, 403, 404, 503}) {
      doThrow(new MeetContextClient.VerificationFailure(status))
          .when(client)
          .verify("a".repeat(43), ID);
      mvc.perform(get(PATH).header("Authorization", "Bearer " + "a".repeat(43)))
          .andExpect(status().is(status))
          .andExpect(content().contentType("application/problem+json"))
          .andExpect(
              content()
                  .string(
                      org.hamcrest.Matchers.not(
                          org.hamcrest.Matchers.containsString("a".repeat(43)))));
    }
  }

  @Test
  void anAnswerBurstCannotTakeAllReadVerificationCapacity() throws Exception {
    burst(false);
  }

  @Test
  void queuedWritesFailClosedWhenTheRuntimeFenceIsLost() throws Exception {
    burst(true);
  }

  private void burst(boolean fenceLost) throws Exception {
    var client = mock(MeetContextClient.class);
    var activations = mock(ActivationService.class);
    var principal =
        new LaunchPrincipal(
            ID,
            "call",
            "room",
            "subject",
            "quiz",
            "participant",
            "speaker",
            List.of("quiz:read", "quiz:answer"),
            Instant.now().plusSeconds(120),
            true);
    var entered = new java.util.concurrent.CountDownLatch(32);
    var release = new java.util.concurrent.CountDownLatch(1);
    when(client.verify("a".repeat(43), ID)).thenReturn(principal);
    when(client.verify("b".repeat(43), ID)).thenReturn(principal);
    var fence = fence();
    var filter = new LaunchAuthenticationFilter(client, activations, fence);
    try (var pool = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
      var writes = new java.util.ArrayList<java.util.concurrent.Future<Integer>>();
      for (int n = 0; n < 32; n++)
        writes.add(pool.submit(() -> request(filter, "POST", "a", entered, release)));
      assertTrue(entered.await(2, java.util.concurrent.TimeUnit.SECONDS));
      var waiting = pool.submit(() -> request(filter, "POST", "a", entered, release));
      org.awaitility.Awaitility.await()
          .during(java.time.Duration.ofMillis(100))
          .atMost(java.time.Duration.ofSeconds(1))
          .until(() -> !waiting.isDone());
      assertEquals(
          200,
          pool.submit(() -> request(filter, "GET", "b"))
              .get(1, java.util.concurrent.TimeUnit.SECONDS));
      verify(client, times(32)).verify("a".repeat(43), ID);
      verify(client).verify("b".repeat(43), ID);
      if (fenceLost) when(fence.isRunning()).thenReturn(false);
      else
        when(client.verify("a".repeat(43), ID))
            .thenThrow(new MeetContextClient.VerificationFailure(403));
      release.countDown();
      for (var write : writes)
        assertEquals(200, write.get(2, java.util.concurrent.TimeUnit.SECONDS));
      assertEquals(fenceLost ? 503 : 403, waiting.get(2, java.util.concurrent.TimeUnit.SECONDS));
      verify(client, times(fenceLost ? 32 : 33)).verify("a".repeat(43), ID);
    } finally {
      release.countDown();
    }
    when(fence.isRunning()).thenReturn(true);
    when(client.verify("c".repeat(43), ID))
        .thenThrow(new MeetContextClient.VerificationFailure(403));
    for (int n = 0; n < 40; n++) assertEquals(403, request(filter, "POST", "c"));
    assertEquals(
        200, request(filter, "POST", "b")); // Failed authentication did not leak admission permits.
        assertNull(SecurityContextHolder.getContext().getAuthentication());
  }

  @Test
  void fenceLossDuringAuthorityCheckPreventsTheBusinessHandler() throws Exception {
    var client = mock(MeetContextClient.class);
    var fence = fence();
    var activations = mock(ActivationService.class);
    var principal =
        new LaunchPrincipal(
            ID,
            "call",
            "room",
            "subject",
            "quiz",
            "participant",
            "speaker",
            List.of("quiz:read", "quiz:answer"),
            Instant.now().plusSeconds(120),
            true);
    when(client.verify("a".repeat(43), ID))
        .thenAnswer(
            call -> {
              when(fence.isRunning()).thenReturn(false);
              return principal;
            });
    assertEquals(
        503, request(new LaunchAuthenticationFilter(client, activations, fence), "POST", "a"));
  }

  private static ru.itmo.plugins.quiz.runtime.SingletonFence fence() {
    var fence = mock(ru.itmo.plugins.quiz.runtime.SingletonFence.class);
    when(fence.isRunning()).thenReturn(true);
    return fence;
  }

  private static int request(LaunchAuthenticationFilter filter, String method, String token)
      throws Exception {
    return request(filter, method, token, null, null);
  }

  private static int request(
      LaunchAuthenticationFilter filter,
      String method,
      String token,
      java.util.concurrent.CountDownLatch entered,
      java.util.concurrent.CountDownLatch release)
      throws Exception {
    var request = new org.springframework.mock.web.MockHttpServletRequest(method, PATH);
    request.addHeader("Authorization", "Bearer " + token.repeat(43));
    var response = new org.springframework.mock.web.MockHttpServletResponse();
    filter.doFilter(
        request,
        response,
        (req, res) -> {
          assertNotNull(SecurityContextHolder.getContext().getAuthentication());
          if (entered != null) {
            entered.countDown();
            try {
              assertTrue(release.await(4, java.util.concurrent.TimeUnit.SECONDS));
            } catch (InterruptedException e) {
              Thread.currentThread().interrupt();
              throw new jakarta.servlet.ServletException(e);
            }
          }
        });
    assertNull(SecurityContextHolder.getContext().getAuthentication());
    return response.getStatus();
  }
}
