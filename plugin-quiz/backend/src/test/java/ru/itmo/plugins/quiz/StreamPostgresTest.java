package ru.itmo.plugins.quiz;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.net.*;
import java.net.http.*;
import java.io.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.boot.*;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import ru.itmo.plugins.quiz.configuration.SecurityConfiguration;
import ru.itmo.plugins.quiz.platform.*;
import ru.itmo.plugins.quiz.realtime.*;
import ru.itmo.plugins.quiz.runtime.SingletonFence;
import ru.itmo.plugins.quiz.web.EventController;

@Tag("postgres")
class StreamPostgresTest {
  @org.junit.jupiter.api.io.TempDir java.nio.file.Path browserFiles;

  @Configuration(proxyBeanMethods = false)
  @EnableAutoConfiguration
  @Import({
    SecurityConfiguration.class,
    EventController.class,
    NotificationHub.class,
    ru.itmo.plugins.quiz.configuration.AuthoringConfiguration.class,
    ru.itmo.plugins.quiz.web.AuthoringController.class,
    ru.itmo.plugins.quiz.web.RuntimeController.class,
    ru.itmo.plugins.quiz.web.QueryController.class,
    ru.itmo.plugins.quiz.web.ApiErrors.class
  })
  static class Fixture {
    @Bean
    MeetContextClient meet() {
      return mock(MeetContextClient.class);
    }

    @Bean
    ActivationService activations() {
      return mock(ActivationService.class);
    }

    @Bean
    SingletonFence fence() {
      var fence = mock(SingletonFence.class);
      when(fence.isRunning()).thenReturn(true);
      doAnswer(
              call -> {
                ((Runnable) call.getArgument(0)).run();
                return null;
              })
          .when(fence)
          .stop(any(Runnable.class));
      return fence;
    }

    @Bean
    LaunchAuthenticationFilter filter(
        MeetContextClient meet, ActivationService activations, SingletonFence fence) {
      return new LaunchAuthenticationFilter(meet, activations, fence);
    }

    @Bean
    FilterRegistrationBean<LaunchAuthenticationFilter> registration(
        LaunchAuthenticationFilter filter) {
      var registration = new FilterRegistrationBean<>(filter);
      registration.setEnabled(false);
      return registration;
    }
  }

  @Test
  void actualHttpStreamingPrivateRoutingCommitRollbackExpiryAndFenceCleanup() throws Exception {
    try (var postgres = new PostgreSQLContainer("postgres:17.7-alpine")) {
      postgres.start();
      var app = new SpringApplication(Fixture.class);
      try (var context =
              app.run(
                  "--server.port=0",
                  "--spring.datasource.url=" + postgres.getJdbcUrl(),
                  "--spring.datasource.username=" + postgres.getUsername(),
                  "--spring.datasource.password=" + postgres.getPassword(),
                  "--spring.flyway.user=" + postgres.getUsername(),
                  "--spring.flyway.password=" + postgres.getPassword(),
                  "--management.endpoint.health.group.readiness.include=db");
          var http = HttpClient.newHttpClient();
          var pool = Executors.newVirtualThreadPerTaskExecutor()) {
        int port = ((WebServerApplicationContext) context).getWebServer().getPort();
        UUID activation = UUID.randomUUID();
        var jdbc = context.getBean(JdbcTemplate.class);
        jdbc.update(
            """
                    INSERT INTO activation(id,plugin_id,call_id,room_id,status,sdk_status,plugin_version,registry_id,
                    immutable_control_hash,secret_fingerprint,activation_secret_ciphertext,secret_nonce,secret_key_id)
                    VALUES (?,'quiz','call','room','ACTIVE','CONNECTED','1','local',?,?,?,?,'key')
                    """,
            activation,
            new byte[32],
            new byte[32],
            new byte[32],
            new byte[12]);
        var principal =
            new LaunchPrincipal(
                activation,
                "call",
                "room",
                "own",
                "quiz",
                "device",
                "speaker",
                List.of("quiz:read", "quiz:answer"),
                Instant.now().plusSeconds(120),
                true);
        var meet = context.getBean(MeetContextClient.class);
        doReturn(principal).when(meet).verify("a".repeat(43), activation);
        var hub = context.getBean(NotificationHub.class);
        var response = open(http, port, activation);
        assertEquals(200, response.statusCode());
        try (var reader = new BufferedReader(new InputStreamReader(response.body()))) {
          String initial = pool.submit(() -> frame(reader)).get(3, TimeUnit.SECONDS);
          assertTrue(initial.contains("sync.required"));
          assertTrue(initial.contains("viewVersion"));
          assertFalse(initial.contains("stateVersion"));
          var next = pool.submit(() -> frame(reader));
          hub.changed(new MutationNotice(activation, "other", false, false));
          hub.changed(new MutationNotice(activation, null, true, false));
          org.awaitility.Awaitility.await()
              .during(Duration.ofMillis(300))
              .atMost(Duration.ofSeconds(2))
              .until(() -> !next.isDone());
          hub.changed(new MutationNotice(activation, "own", false, false));
          String own = next.get(3, TimeUnit.SECONDS);
          assertTrue(own.contains("state.changed"));
          assertFalse(own.contains("own"));
          assertFalse(own.contains("a".repeat(43)));
          assertFalse(own.contains("optionIds"));
          var notices = new ArrayList<MutationNotice>();
          var tx =
              new TransactionTemplate(
                  new org.springframework.jdbc.datasource.DataSourceTransactionManager(
                      context.getBean(javax.sql.DataSource.class)));
          tx.executeWithoutResult(
              status -> {
                MutationNotice.afterCommit(
                    notices::add, new MutationNotice(activation, null, false, false));
                status.setRollbackOnly();
              });
          assertTrue(notices.isEmpty());
          tx.executeWithoutResult(
              status -> {
                MutationNotice.afterCommit(
                    n -> {
                      notices.add(n);
                      hub.changed(n);
                    },
                    new MutationNotice(activation, null, false, false));
                assertTrue(notices.isEmpty());
              });
          assertEquals(1, notices.size());
          assertTrue(
              pool.submit(() -> frame(reader)).get(3, TimeUnit.SECONDS).contains("state.changed"));
                    // A subsequent current-context verification revokes the already-open stream.
                    when(meet.verify("a".repeat(43), activation))
              .thenThrow(new MeetContextClient.VerificationFailure(403));
          assertEquals("", pool.submit(() -> frame(reader)).get(16, TimeUnit.SECONDS));
        }
        org.awaitility.Awaitility.await()
            .atMost(Duration.ofSeconds(2))
            .until(() -> hub.activeStreams() == 0);
        var shortGrant =
            new LaunchPrincipal(
                activation,
                "call",
                "room",
                "own",
                "quiz",
                "device",
                "speaker",
                principal.permissions(),
                Instant.now().plusSeconds(2),
                true);
        doReturn(shortGrant).when(meet).verify("a".repeat(43), activation);
        try (var reader =
            new BufferedReader(new InputStreamReader(open(http, port, activation).body()))) {
          assertTrue(
              pool.submit(() -> frame(reader)).get(3, TimeUnit.SECONDS).contains("sync.required"));
          assertEquals("", pool.submit(() -> frame(reader)).get(5, TimeUnit.SECONDS));
        }
        doReturn(principal).when(meet).verify("a".repeat(43), activation);
        try (var reader =
            new BufferedReader(new InputStreamReader(open(http, port, activation).body()))) {
          frame(reader);
          when(context.getBean(SingletonFence.class).isRunning()).thenReturn(false);
          assertEquals("", pool.submit(() -> frame(reader)).get(3, TimeUnit.SECONDS));
        }
        assertEquals(0, hub.activeStreams());
      }
    }
  }

  @Test
  void sandboxBrowsersUseRealSdkRestPostgresAndSse() throws Exception {
    try (var postgres = new PostgreSQLContainer("postgres:17.7-alpine")) {
      postgres.start();
      var app = new SpringApplication(Fixture.class);
      try (var context =
          app.run(
              "--server.port=0",
              "--spring.datasource.url=" + postgres.getJdbcUrl(),
              "--spring.datasource.username=" + postgres.getUsername(),
              "--spring.datasource.password=" + postgres.getPassword(),
              "--spring.flyway.user=" + postgres.getUsername(),
              "--spring.flyway.password=" + postgres.getPassword(),
              "--management.endpoint.health.group.readiness.include=db")) {
        int port = ((WebServerApplicationContext) context).getWebServer().getPort();
        UUID activation = UUID.randomUUID();
        var jdbc = context.getBean(JdbcTemplate.class);
        jdbc.update(
            """
                    INSERT INTO activation(id,plugin_id,call_id,room_id,status,sdk_status,plugin_version,registry_id,
                    immutable_control_hash,secret_fingerprint,activation_secret_ciphertext,secret_nonce,secret_key_id)
                    VALUES (?,'quiz','call','room','ACTIVE','CONNECTED','1','local',?,?,?,?,'key')
                    """,
            activation,
            new byte[32],
            new byte[32],
            new byte[32],
            new byte[12]);
        var meet = context.getBean(MeetContextClient.class);
        var authFile = browserFiles.resolve("auth.json");
        java.nio.file.Files.writeString(authFile, "{}");
        for (String actor : List.of("moderator", "speaker")) {
          var principal =
              new LaunchPrincipal(
                  activation,
                  "call",
                  "room",
                  actor,
                  "quiz",
                  "device-" + actor,
                  actor,
                  "moderator".equals(actor)
                      ? List.of("quiz:read", "quiz:answer", "quiz:manage")
                      : List.of("quiz:read", "quiz:answer"),
                  Instant.now().plusSeconds(240),
                  true);
          doAnswer(
                  invocation -> {
                    var flags =
                        tools.jackson.databind.json.JsonMapper.builder()
                            .build()
                            .readTree(java.nio.file.Files.readString(authFile));
                    if ("moderator".equals(actor) && flags.path("revoked").asBoolean())
                      throw new MeetContextClient.VerificationFailure(401);
                    if ("moderator".equals(actor) && flags.path("demote").asBoolean())
                      return new LaunchPrincipal(
                          activation,
                          "call",
                          "room",
                          actor,
                          "quiz",
                          "device-" + actor,
                          "speaker",
                          List.of("quiz:read", "quiz:answer"),
                          Instant.now().plusSeconds(120),
                          true);
                    return principal;
                  })
              .when(meet)
              .verify(("moderator".equals(actor) ? "a" : "b").repeat(43), activation);
          jdbc.update(
              "INSERT INTO activation_member VALUES (?, ?, ?, ?, true, clock_timestamp())",
              activation,
              actor,
              "device-" + actor,
              actor);
        }
        jdbc.update(
            "UPDATE activation SET roster_version=1,roster_observed_at=clock_timestamp() WHERE id=?",
            activation);
        var process =
            new ProcessBuilder(
                    "node",
                    "../frontend/test/browser-integration.mjs",
                    Integer.toString(port),
                    activation.toString(),
                    authFile.toString())
                .redirectErrorStream(true)
                .start();
        String output;
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
          var logs =
              pool.submit(
                  () ->
                      new String(
                          process.getInputStream().readAllBytes(),
                          java.nio.charset.StandardCharsets.UTF_8));
          if (!process.waitFor(120, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            fail("Browser integration timed out");
          }
          output = logs.get(5, TimeUnit.SECONDS);
        } finally {
          process.destroyForcibly();
        }
        assertEquals(0, process.exitValue(), output);
        System.out.println(output);
        assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM answer", Integer.class));
        assertEquals(
            3,
            jdbc.queryForObject(
                "SELECT count(*) FROM quiz WHERE state='COMPLETED'", Integer.class));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM quiz_template", Integer.class));
      }
    }
  }

  private static HttpResponse<InputStream> open(HttpClient http, int port, UUID activation)
      throws Exception {
    return http.send(
        HttpRequest.newBuilder(
                URI.create(
                    "http://localhost:" + port + "/api/v1/activations/" + activation + "/events"))
            .header("Authorization", "Bearer " + "a".repeat(43))
            .header("Origin", "null")
            .GET()
            .build(),
        HttpResponse.BodyHandlers.ofInputStream());
  }

  private static String frame(BufferedReader reader) throws IOException {
    var result = new StringBuilder();
    String line;
    while ((line = reader.readLine()) != null) {
      if (line.isEmpty() && !result.isEmpty()) break;
      result.append(line);
    }
    return result.toString();
  }
}
