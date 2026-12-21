package ru.itmo.plugins.quiz;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.*;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import ru.itmo.plugins.quiz.platform.*;
import ru.itmo.plugins.quiz.realtime.NotificationHub;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Supplementary Quiz/PG/HTTP capacity evidence. Does NOT measure real Meet or full authorization chain. */
@Tag("postgres")
class LoadPostgresTest {
  final JsonMapper json = JsonMapper.builder().build();

  record Actor(UUID activation, String grant, String subject) {}

  record Run(UUID quiz, UUID question, UUID option) {}

  record Stream(Actor actor, InputStream input, BufferedReader reader) {}

  @Test
  void tenCallsThirtySubjectsWithThreeHundredStreamsAndConcurrentReceipts() throws Exception {
        // REQ-020/022/024: keep production Tomcat connection bounds while streams remain connected.
        try (var postgres = new PostgreSQLContainer("postgres:17.7-alpine")) {
      postgres.start();
      try (var context =
              new SpringApplication(StreamPostgresTest.Fixture.class)
                  .run(
                      "--server.port=0",
                      "--spring.datasource.url=" + postgres.getJdbcUrl(),
                      "--spring.datasource.username=" + postgres.getUsername(),
                      "--spring.datasource.password=" + postgres.getPassword(),
                      "--spring.flyway.user=" + postgres.getUsername(),
                      "--spring.flyway.password=" + postgres.getPassword(),
                      "--management.endpoint.health.group.readiness.include=db");
          var http =
              HttpClient.newBuilder()
                  .connectTimeout(Duration.ofSeconds(5))
                  .version(HttpClient.Version.HTTP_1_1)
                  .build();
          var pool = Executors.newVirtualThreadPerTaskExecutor()) {
        int port = ((WebServerApplicationContext) context).getWebServer().getPort();
        var jdbc = context.getBean(JdbcTemplate.class);
        var meet = context.getBean(MeetContextClient.class);
        var principals = new ConcurrentHashMap<String, LaunchPrincipal>();
        var verifications = new AtomicLong();
        doAnswer(
                call -> {
                  verifications.incrementAndGet();
                  var p = principals.get(call.<String>getArgument(0));
                  assertNotNull(p);
                  assertEquals(p.activationId(), call.getArgument(1));
                  return p;
                })
            .when(meet)
            .verify(anyString(), any(UUID.class));
        var actors = new ArrayList<Actor>();
        var runs = new HashMap<UUID, Run>();
        for (int c = 0; c < 10; c++) {
          UUID activation = UUID.randomUUID();
          String call = "load-call-" + c;
          jdbc.update(
              """
                        INSERT INTO activation(id,plugin_id,call_id,room_id,status,sdk_status,plugin_version,registry_id,
                        immutable_control_hash,secret_fingerprint,activation_secret_ciphertext,secret_nonce,secret_key_id,roster_version,roster_observed_at)
                        VALUES (?,'quiz',?,'load-room','ACTIVE','CONNECTED','1','test',?,?,?,?,'test',1,clock_timestamp())
                        """,
              activation,
              call,
              new byte[32],
              new byte[32],
              new byte[32],
              new byte[12]);
          Actor moderator = null;
          for (int s = 0; s < 30; s++) {
            String subject = "subject-" + s;
            String grant =
                Base64.getUrlEncoder()
                    .withoutPadding()
                    .encodeToString(java.security.SecureRandom.getSeed(32));
            var actor = new Actor(activation, grant, subject);
            actors.add(actor);
            if (s == 0) moderator = actor;
            String role = s == 0 ? "moderator" : "speaker";
            principals.put(
                grant,
                new LaunchPrincipal(
                    activation,
                    call,
                    "load-room",
                    subject,
                    "quiz",
                    "device-" + s,
                    role,
                    s == 0
                        ? List.of("quiz:read", "quiz:answer", "quiz:manage")
                        : List.of("quiz:read", "quiz:answer"),
                    Instant.now().plusSeconds(180),
                    true));
            jdbc.update(
                "INSERT INTO activation_member VALUES (?,?,?,?,true,clock_timestamp())",
                activation,
                subject,
                "device-" + s,
                role);
          }
          var created =
              request(
                  http,
                  port,
                  moderator,
                  "/quizzes",
                  Map.of(
                      "requestId",
                      UUID.randomUUID(),
                      "format",
                      "import-v1",
                      "saveAs",
                      "READY",
                      "definition",
                      Map.of(
                          "title",
                          "Load",
                          "questions",
                          List.of(
                              Map.of(
                                  "text",
                                  "Q",
                                  "multiple",
                                  false,
                                  "options",
                                  List.of("A", "B"),
                                  "correct",
                                  List.of(0))))),
                  201);
          UUID quiz = UUID.fromString(created.path("quizId").asString());
          request(
              http,
              port,
              moderator,
              "/commands",
              Map.of(
                  "requestId",
                  UUID.randomUUID(),
                  "quizId",
                  quiz,
                  "type",
                  "START",
                  "expectedControlVersion",
                  0),
              200);
          var q = request(http, port, moderator, "/state", null, 200).path("currentQuestion");
          runs.put(
              activation,
              new Run(
                  quiz,
                  UUID.fromString(q.path("id").asString()),
                  UUID.fromString(q.path("options").get(0).path("id").asString())));
        }
        var streams = new CopyOnWriteArrayList<Stream>();
        try {
                    // Batch ramp-up models bounded reconnect backoff, then all300 remain open during the burst.
                    for (int begin = 0; begin < actors.size(); begin += 30) {
            var openings = new ArrayList<Future<Stream>>();
            for (var actor : actors.subList(begin, begin + 30))
              openings.add(
                  pool.submit(
                      () -> {
                        var response =
                            http.send(
                                builder(port, actor, "/events").GET().build(),
                                HttpResponse.BodyHandlers.ofInputStream());
                        assertEquals(200, response.statusCode());
                        var input = response.body();
                        var stream =
                            new Stream(
                                actor, input, new BufferedReader(new InputStreamReader(input)));
                        streams.add(stream);
                        assertEquals(
                            "sync.required",
                            json.readTree(frame(stream.reader())).path("type").asString());
                        return stream;
                      }));
            for (var opening : openings) opening.get(15, TimeUnit.SECONDS);
          }
          assertEquals(300, context.getBean(NotificationHub.class).activeStreams());
          var updates = new ArrayList<Future<?>>();
          for (var stream : streams)
            updates.add(
                pool.submit(
                    () -> {
                      JsonNode hint;
                      do {
                        hint = json.readTree(frame(stream.reader()));
                      } while (!"state.changed".equals(hint.path("type").asString()));
                      assertEquals(
                          stream.actor().activation().toString(),
                          hint.path("activationId").asString());
                      assertFalse(hint.has("optionIds"));
                      assertFalse(hint.has("subjectId"));
                      assertFalse(hint.has("correctOptionIds"));
                      if (!stream.actor().subject().equals("subject-0")) {
                        assertFalse(hint.has("stateVersion"));
                        assertEquals(1, hint.path("viewVersion").path("answerRevision").asInt());
                      }
                      return null;
                    }));
          var gate = new CountDownLatch(1);
          var latencies = new CopyOnWriteArrayList<Long>();
          var submissions = new ArrayList<Future<?>>();
          long beforeVerifications = verifications.get();
          for (var actor : actors)
            submissions.add(
                pool.submit(
                    () -> {
                      gate.await();
                      var run = runs.get(actor.activation());
                      var payload =
                          Map.of(
                              "requestId",
                              UUID.randomUUID(),
                              "quizId",
                              run.quiz(),
                              "questionId",
                              run.question(),
                              "optionIds",
                              List.of(run.option()),
                              "expectedAnswerRevision",
                              0);
                      long began = System.nanoTime();
                      var ack = request(http, port, actor, "/answers", payload, 200);
                      latencies.add(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - began));
                      assertEquals(ack, request(http, port, actor, "/answers", payload, 200));
                      return null;
                    }));
          gate.countDown();
          for (var submission : submissions) submission.get(30, TimeUnit.SECONDS);
          for (var update : updates) update.get(10, TimeUnit.SECONDS);
          assertEquals(300, jdbc.queryForObject("SELECT count(*) FROM answer", Integer.class));
          assertEquals(
              300, jdbc.queryForObject("SELECT count(*) FROM answer_selection", Integer.class));
          assertEquals(
              300, jdbc.queryForObject("SELECT count(*) FROM question_participant", Integer.class));
          assertEquals(
              0,
              jdbc.queryForObject("SELECT count(*) FROM answer WHERE revision<>1", Integer.class));
          assertTrue(
              verifications.get() - beforeVerifications >= 600,
              "Every original and replay request verifies context");
          for (var actor : actors) {
            var state = request(http, port, actor, "/state", null, 200);
            assertEquals(1, state.path("ownAnswer").path("revision").asInt());
            if (!actor.subject().equals("subject-0")) {
              assertFalse(state.has("stateVersion"));
              assertFalse(state.has("moderatorStats"));
              assertTrue(state.path("feedback").isNull());
            }
          }
          assertEquals(300, context.getBean(NotificationHub.class).activeStreams());
          Collections.sort(latencies);
          var evidence =
              Map.of(
                  "scope",
                  "Quiz HTTP+PostgreSQL only; Meet verification fixture; NOT full platform acceptance",
                  "calls",
                  10,
                  "subjects",
                  300,
                  "streams",
                  300,
                  "acceptedAnswers",
                  300,
                  "replays",
                  300,
                  "submitAckMillis",
                  Map.of(
                      "p50",
                      latencies.get(149),
                      "p95",
                      latencies.get(284),
                      "p99",
                      latencies.get(296),
                      "max",
                      latencies.getLast()),
                  "authorizationCalls",
                  verifications.get(),
                  "java",
                  System.getProperty("java.version"),
                  "processors",
                  Runtime.getRuntime().availableProcessors());
          Files.createDirectories(Path.of("build/reports/quiz"));
          Files.writeString(
              Path.of("build/reports/quiz/load-fixture.json"), json.writeValueAsString(evidence));
          System.out.println(json.writeValueAsString(evidence));
        } finally {
          for (var stream : streams) stream.input().close();
          pool.shutdownNow();
          http.shutdownNow();
        }
      }
    }
  }

  String frame(BufferedReader reader) throws IOException {
    var data = new StringBuilder();
    String line;
    while ((line = reader.readLine()) != null) {
      if (line.isEmpty() && !data.isEmpty()) return data.toString();
      if (line.startsWith("data:")) data.append(line.substring(5));
    }
    throw new EOFException("Stream closed before expected event");
  }

  HttpRequest.Builder builder(int port, Actor actor, String path) {
    return HttpRequest.newBuilder(
            URI.create(
                "http://localhost:" + port + "/api/v1/activations/" + actor.activation() + path))
        .timeout(Duration.ofSeconds(12))
        .header("Authorization", "Bearer " + actor.grant())
        .header("Origin", "null");
  }

  JsonNode request(HttpClient http, int port, Actor actor, String path, Object payload, int status)
      throws Exception {
    var request = builder(port, actor, path);
    if (payload == null) request.GET();
    else
      request
          .header("Content-Type", "application/json")
          .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(payload)));
    var response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    if (response.statusCode() != status) {
      String code;
      try {
        code = json.readTree(response.body()).path("code").asString();
      } catch (Exception malformed) {
        code = "UNKNOWN";
      }
      System.err.println(
          "load HTTP failure: "
              + path
              + " status="
              + response.statusCode()
              + " code="
              + (code.matches("[A-Z_]{1,60}") ? code : "UNKNOWN"));
    }
    assertEquals(status, response.statusCode(), "Unexpected status for " + path);
    return json.readTree(response.body());
  }
}
