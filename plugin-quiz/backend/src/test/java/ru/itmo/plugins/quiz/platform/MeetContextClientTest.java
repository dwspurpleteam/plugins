package ru.itmo.plugins.quiz.platform;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import ru.itmo.plugins.quiz.configuration.QuizProperties;
import tools.jackson.databind.json.JsonMapper;

class MeetContextClientTest {
  @TempDir Path temp;

  @Test
  void verifiesEveryTimeAndUsesOnlyScopedHeaderWithSafeFailures() throws Exception {
    var key = temp.resolve("key");
    Files.writeString(key, "k".repeat(43));
    var host =
        new QuizProperties.Host(
            URI.create("https://meet.example/meet"),
            key,
            Duration.ofSeconds(1),
            Duration.ofSeconds(2),
            URI.create("https://calls.vareonix.cc/apps/plugin-quiz/api/v1"));
    var http = mock(HttpClient.class);
    @SuppressWarnings("unchecked")
    HttpResponse<String> response = mock(HttpResponse.class);
    when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
        .thenReturn(response);
    var id = UUID.randomUUID();
    var principal =
        new LaunchPrincipal(
            id,
            "RM_call",
            "room",
            "subject",
            "quiz",
            "participant",
            "speaker",
            List.of("quiz:read", "quiz:answer"),
            Instant.now().plusSeconds(120),
            true);
    when(response.statusCode()).thenReturn(200);
    when(response.body())
        .thenReturn(JsonMapper.builder().build().writeValueAsString(platform(principal)));
    var metrics = new SimpleMeterRegistry();
    var client = new MeetContextClient(host, metrics, http);
    assertEquals(principal, client.verify("a".repeat(43), id));
    assertEquals(principal, client.verify("a".repeat(43), id));
    var capture = org.mockito.ArgumentCaptor.forClass(HttpRequest.class);
    verify(http, times(2)).send(capture.capture(), any(HttpResponse.BodyHandler.class));
    assertEquals(
        "https://meet.example/meet/internal-api/v1/plugin-services/activations/"
            + id
            + "/grants/verify",
        capture.getValue().uri().toString());
    assertEquals(
        "Bearer " + "k".repeat(43),
        capture.getValue().headers().firstValue("Authorization").orElseThrow());
    when(response.statusCode()).thenReturn(403);
    assertEquals(
        403,
        assertThrows(
                MeetContextClient.VerificationFailure.class,
                () -> client.verify("a".repeat(43), id))
            .status());
    when(response.statusCode()).thenReturn(500);
    assertEquals(
        503,
        assertThrows(
                MeetContextClient.VerificationFailure.class,
                () -> client.verify("a".repeat(43), id))
            .status());
    when(response.statusCode()).thenReturn(200);
    when(response.body()).thenReturn("secret malformed response");
    var failure =
        assertThrows(
            MeetContextClient.VerificationFailure.class, () -> client.verify("a".repeat(43), id));
    assertFalse(failure.toString().contains("secret"));
    assertEquals(
        5,
        metrics.find("quiz.host.verify.requests").counters().stream()
            .mapToDouble(c -> c.count())
            .sum());
  }

  @Test
  void verificationConcurrencyIsBoundedWithoutCachingOrSkippingChecks() throws Exception {
    var key = temp.resolve("concurrency-key");
    Files.writeString(key, "k".repeat(43));
    var metrics = new SimpleMeterRegistry();
    var host =
        new QuizProperties.Host(
            URI.create("https://meet.example"),
            key,
            Duration.ofSeconds(1),
            Duration.ofSeconds(2),
            URI.create("https://calls.vareonix.cc/apps/plugin-quiz/api/v1"));
    var http = mock(HttpClient.class);
    @SuppressWarnings("unchecked")
    HttpResponse<String> response = mock(HttpResponse.class);
    when(response.statusCode()).thenReturn(200);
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
            List.of("quiz:read", "quiz:answer"),
            Instant.now().plusSeconds(120),
            true);
    when(response.body())
        .thenReturn(JsonMapper.builder().build().writeValueAsString(platform(principal)));
    var entered = new java.util.concurrent.CountDownLatch(64);
    var release = new java.util.concurrent.CountDownLatch(1);
    when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
        .thenAnswer(
            call -> {
              entered.countDown();
              release.await(5, java.util.concurrent.TimeUnit.SECONDS);
              return response;
            });
    try (var client = new MeetContextClient(host, metrics, http);
        var pool = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
      var futures = new java.util.ArrayList<java.util.concurrent.Future<LaunchPrincipal>>();
      for (int n = 0; n < 64; n++)
        futures.add(pool.submit(() -> client.verify("a".repeat(43), activation)));
      assertTrue(entered.await(3, java.util.concurrent.TimeUnit.SECONDS));
      assertEquals(
          503,
          assertThrows(
                  MeetContextClient.VerificationFailure.class,
                  () -> client.verify("a".repeat(43), activation))
              .status());
      release.countDown();
      for (var future : futures)
        assertEquals(principal, future.get(3, java.util.concurrent.TimeUnit.SECONDS));
      client.verify("a".repeat(43), activation);
      verify(http, times(65)).send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));
      assertEquals(
          1,
          metrics
              .counter("quiz.host.verify.requests", "operation", "verify", "outcome", "overloaded")
              .count());
    } finally {
      release.countDown();
      metrics.close();
    }
  }

  @Test
  void shortHealthyBurstWaitsForAuthorityCapacityAndStillVerifiesEveryCaller() throws Exception {
    var key = temp.resolve("burst-key");
    Files.writeString(key, "k".repeat(43));
    var metrics = new SimpleMeterRegistry();
    var host =
        new QuizProperties.Host(
            URI.create("https://meet.example"),
            key,
            Duration.ofSeconds(1),
            Duration.ofSeconds(2),
            URI.create("https://calls.vareonix.cc/apps/plugin-quiz/api/v1"));
    var http = mock(HttpClient.class);
    @SuppressWarnings("unchecked")
    HttpResponse<String> response = mock(HttpResponse.class);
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
            List.of("quiz:read", "quiz:answer"),
            Instant.now().plusSeconds(120),
            true);
    when(response.statusCode()).thenReturn(200);
    when(response.body())
        .thenReturn(JsonMapper.builder().build().writeValueAsString(platform(principal)));
    var entered = new java.util.concurrent.CountDownLatch(64);
    var release = new java.util.concurrent.CountDownLatch(1);
    when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
        .thenAnswer(
            call -> {
              entered.countDown();
              assertTrue(release.await(3, java.util.concurrent.TimeUnit.SECONDS));
              return response;
            });
    try (var client = new MeetContextClient(host, metrics, http);
        var pool = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
      var futures = new java.util.ArrayList<java.util.concurrent.Future<LaunchPrincipal>>();
      for (int n = 0; n < 64; n++)
        futures.add(pool.submit(() -> client.verify("a".repeat(43), activation)));
      assertTrue(entered.await(2, java.util.concurrent.TimeUnit.SECONDS));
      var queued = pool.submit(() -> client.verify("a".repeat(43), activation));
      org.awaitility.Awaitility.await()
          .during(Duration.ofMillis(100))
          .atMost(Duration.ofSeconds(1))
          .until(() -> !queued.isDone());
      release.countDown();
      for (var future : futures)
        assertEquals(principal, future.get(2, java.util.concurrent.TimeUnit.SECONDS));
      assertEquals(principal, queued.get(2, java.util.concurrent.TimeUnit.SECONDS));
      verify(http, times(65)).send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));
      assertEquals(
          65,
          metrics
              .counter("quiz.host.verify.requests", "operation", "verify", "outcome", "verified")
              .count());
    } finally {
      release.countDown();
      metrics.close();
    }
  }

  private static MeetContextClient.PlatformPrincipal platform(LaunchPrincipal p) {
    return new MeetContextClient.PlatformPrincipal(
        2,
        p.pluginId(),
        p.activationId(),
        p.roomId(),
        p.callId(),
        new MeetContextClient.Session(p.participantIdentity()),
        p.subjectId(),
        new MeetContextClient.Identity("account", true),
        p.role(),
        java.util.Map.of("meetingJoin", true),
        "https://calls.vareonix.cc/apps/plugin-quiz/api/v1",
        List.of("plugin.api"),
        p.expiresAt(),
        Instant.now());
  }
}
