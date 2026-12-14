package ru.itmo.plugins.quiz.platform;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import ru.itmo.plugins.quiz.configuration.QuizProperties;
import tools.jackson.databind.json.JsonMapper;

/** No response cache. Uses default JVM trust and hostname verification, never follows redirects. */
public final class MeetContextClient implements AutoCloseable {
  private final QuizProperties.Host host;
  private final HttpClient http;
  private final MeterRegistry metrics;
  private static final int VERIFICATION_CONCURRENCY =
      64; // Bounds all actual authority calls, including SSE checks.
    private final java.util.concurrent.Semaphore verificationSlots =
      new java.util.concurrent.Semaphore(VERIFICATION_CONCURRENCY, true);
  private final String serviceKey;
  private final JsonMapper json = JsonMapper.builder().build();

  public MeetContextClient(QuizProperties.Host host, MeterRegistry metrics) {
    this(
        host,
        metrics,
        HttpClient.newBuilder()
            .connectTimeout(host.connectTimeout())
            .followRedirects(HttpClient.Redirect.NEVER)
            .build());
  }

  MeetContextClient(QuizProperties.Host host, MeterRegistry metrics, HttpClient http) {
    this.host = host;
    this.metrics = metrics;
    this.http = http;
    metrics.gauge(
        "quiz.host.verify.inflight",
        verificationSlots,
        slots -> VERIFICATION_CONCURRENCY - slots.availablePermits());
    try {
      serviceKey = Files.readString(host.serviceKeyFile(), StandardCharsets.UTF_8).strip();
      if (!serviceKey.matches("[A-Za-z0-9_-]{43}")) throw new IllegalArgumentException();
    } catch (Exception exception) {
      throw new IllegalStateException("Cannot load Meet service credential");
    }
  }

  public LaunchPrincipal verify(String accessToken, UUID activationId) {
    if (accessToken == null || !accessToken.matches("[A-Za-z0-9_-]{43}") || activationId == null) {
      throw new VerificationFailure(401);
    }
    var sample = Timer.start(metrics);
    String outcome = "unavailable";
    boolean acquired = false;
    try {
            // A healthy simultaneous audience burst must wait its turn, rather than fail before
            // any authority request. HTTP worker/connection limits bound callers; the wait is
            // finite and every admitted request still performs its own current verification.
            acquired =
          verificationSlots.tryAcquire(
              host.requestTimeout().toNanos(), java.util.concurrent.TimeUnit.NANOSECONDS);
      if (!acquired) {
        outcome = "overloaded";
        throw new VerificationFailure(503);
      }
      String base = host.baseUrl().toString().replaceAll("/+$", "");
      var request =
          HttpRequest.newBuilder(
                  java.net.URI.create(
                      base
                          + "/internal-api/v1/plugin-services/activations/"
                          + activationId
                          + "/grants/verify"))
              .timeout(host.requestTimeout())
              .header("Content-Type", "application/json")
              .header("Accept", "application/json")
              .header("Authorization", "Bearer " + serviceKey)
              .POST(
                  HttpRequest.BodyPublishers.ofString(
                      json.writeValueAsString(Map.of("accessToken", accessToken))))
              .build();
      var response =
          http.send(
              request,
              info ->
                  HttpResponse.BodySubscribers.limiting(
                      HttpResponse.BodySubscribers.ofString(StandardCharsets.UTF_8), 65536));
      if (response.statusCode() != 200) {
        int status =
            switch (response.statusCode()) {
              case 401, 403, 404 -> response.statusCode();
              default -> 503;
            };
        outcome = status == 503 ? "unavailable" : "denied";
        throw new VerificationFailure(status);
      }
      if (response.body().length() > 65536) throw new VerificationFailure(503);
      var facts = json.readValue(response.body(), PlatformPrincipal.class);
      if (facts.schemaVersion() != 2
          || !"quiz".equals(facts.pluginId())
          || !java.util.List.of("plugin.api").equals(facts.scopes())
          || !host.apiBaseUrl().toString().equals(facts.audience())
          || !activationId.equals(facts.activationId())
          || facts.checkedAt() == null
          || facts.session() == null) throw new VerificationFailure(401);
      var principal = QuizAccessPolicy.principal(facts);
      if (!activationId.equals(principal.activationId())
          || !principal.expiresAt().isAfter(Instant.now())) {
        outcome = "denied";
        throw new VerificationFailure(401);
      }
      outcome = "verified";
      return principal;
    } catch (VerificationFailure exception) {
      throw exception;
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
      throw new VerificationFailure(503);
    } catch (Exception exception) {
      throw new VerificationFailure(503);
    } finally {
      if (acquired) verificationSlots.release();
      sample.stop(
          Timer.builder("quiz.host.verify.duration")
              .tag("operation", "verify")
              .tag("outcome", outcome)
              .register(metrics));
      metrics
          .counter("quiz.host.verify.requests", "operation", "verify", "outcome", outcome)
          .increment();
    }
  }

  @Override
  public void close() {
    http.close();
  }

  public record Member(String subjectId, String participantIdentity, String role) {
    public Member {
      identifier(subjectId);
      identifier(participantIdentity);
      if (!java.util.Set.of("speaker", "moderator").contains(role == null ? "" : role))
        throw new IllegalArgumentException();
    }
  }

  public record Roster(
      String roomId,
      String callId,
      Instant capturedAt,
      long version,
      java.util.List<Member> members) {
    public Roster {
      identifier(roomId);
      identifier(callId);
      if (capturedAt == null
          || version < 1
          || version > 9007199254740991L
          || members == null
          || members.size() > 10000
          || members.stream().anyMatch(java.util.Objects::isNull))
        throw new IllegalArgumentException();
      members = java.util.List.copyOf(members);
    }
  }

  public record Lifecycle(
      String roomId, String callId, String state, Instant observedAt, Instant endedAt) {
    public Lifecycle {
      identifier(callId);
      if (roomId != null) identifier(roomId);
      if (!java.util.Set.of("ACTIVE", "ENDED").contains(state == null ? "" : state)
          || observedAt == null
          || ("ACTIVE".equals(state) && (roomId == null || endedAt != null)))
        throw new IllegalArgumentException();
    }
  }

  public record Session(String id) {}

  public record Identity(String kind, boolean identified) {}

  public record PlatformPrincipal(
      int schemaVersion,
      String pluginId,
      UUID activationId,
      String roomId,
      String runtimeCallId,
      Session session,
      String subjectId,
      Identity identity,
      String platformRole,
      Map<String, Boolean> platformPermissions,
      String audience,
      java.util.List<String> scopes,
      Instant expiresAt,
      Instant checkedAt) {}

  public record PlatformMember(
      String subjectId,
      Session session,
      Identity identity,
      String platformRole,
      Map<String, Boolean> platformPermissions) {}

  public record PlatformRoster(
      int schemaVersion,
      String pluginId,
      UUID activationId,
      String roomId,
      String runtimeCallId,
      Instant capturedAt,
      Instant observedAt,
      long version,
      java.util.List<PlatformMember> members) {}

  public record PlatformLifecycle(
      int schemaVersion,
      String pluginId,
      UUID activationId,
      String roomId,
      String runtimeCallId,
      String state,
      Instant observedAt,
      Instant endedAt) {}

  public Roster roster(UUID activationId, String roomId, String callId) {
    var snapshot = read("/activations/" + activationId + "/roster", PlatformRoster.class, "roster");
    if (snapshot.schemaVersion() != 2
        || !"quiz".equals(snapshot.pluginId())
        || !activationId.equals(snapshot.activationId())
        || !roomId.equals(snapshot.roomId())
        || !callId.equals(snapshot.runtimeCallId())
        || snapshot.members() == null
        || snapshot.members().size() > 10000) throw new VerificationFailure(503);
    var members =
        snapshot.members().stream()
            .filter(
                member ->
                    QuizAccessPolicy.eligible(
                        member.identity(), member.platformRole(), member.platformPermissions()))
            .map(
                member ->
                    new Member(member.subjectId(), member.session().id(), member.platformRole()))
            .toList();
    return new Roster(roomId, callId, snapshot.capturedAt(), snapshot.version(), members);
  }

  public Lifecycle lifecycle(UUID activationId, String callId, String roomId) {
    var state =
        read("/activations/" + activationId + "/lifecycle", PlatformLifecycle.class, "lifecycle");
    if (state.schemaVersion() != 2
        || !"quiz".equals(state.pluginId())
        || !activationId.equals(state.activationId())
        || !callId.equals(state.runtimeCallId())
        || (roomId != null && state.roomId() != null && !roomId.equals(state.roomId())))
      throw new VerificationFailure(503);
    return new Lifecycle(
        state.roomId(), callId, state.state(), state.observedAt(), state.endedAt());
  }

  private <T> T read(String path, Class<T> type, String operation) {
    var sample = Timer.start(metrics);
    String outcome = "unavailable";
    try {
      var request =
          HttpRequest.newBuilder(
                  java.net.URI.create(
                      host.baseUrl().toString().replaceAll("/+$", "")
                          + "/internal-api/v1/plugin-services"
                          + path))
              .timeout(host.requestTimeout())
              .header("Accept", "application/json")
              .header("Authorization", "Bearer " + serviceKey)
              .GET()
              .build();
      var response =
          http.send(
              request,
              info ->
                  HttpResponse.BodySubscribers.limiting(
                      HttpResponse.BodySubscribers.ofString(StandardCharsets.UTF_8),
                      4 * 1024 * 1024));
      if (response.statusCode() != 200) throw new VerificationFailure(503);
      T value = json.readValue(response.body(), type);
      outcome = "verified";
      return value;
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
      throw new VerificationFailure(503);
    } catch (Exception exception) {
      throw new VerificationFailure(503);
    } finally {
      sample.stop(
          Timer.builder("quiz.host." + operation + ".duration")
              .tag("operation", operation)
              .tag("outcome", outcome)
              .register(metrics));
      metrics
          .counter(
              "quiz.host." + operation + ".requests", "operation", operation, "outcome", outcome)
          .increment();
    }
  }

  private static String path(String value) {
    identifier(value);
    return java.net.URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
  }

  private static void identifier(String value) {
    if (value == null || value.isEmpty() || value.codePointCount(0, value.length()) > 256)
      throw new IllegalArgumentException();
  }

  public static final class VerificationFailure extends RuntimeException {
    private final int status;
    private final String code;

    public VerificationFailure(int status) {
      this(status, null);
    }

    public VerificationFailure(int status, String code) {
      super("Meet verification rejected or unavailable");
      this.status = status;
      this.code = code;
    }

    public String code() {
      return code;
    }

    public int status() {
      return status;
    }
  }
}
