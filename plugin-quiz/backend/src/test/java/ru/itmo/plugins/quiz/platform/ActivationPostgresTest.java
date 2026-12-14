package ru.itmo.plugins.quiz.platform;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import ru.itmo.plugins.quiz.JpaPersistenceFixture;
import ru.itmo.plugins.quiz.configuration.QuizProperties;

@Tag("postgres")
class ActivationPostgresTest {
  @org.junit.jupiter.api.AutoClose JpaPersistenceFixture persistence;
  @TempDir Path temp;

  @Test
  void durableIdempotencyStopTombstonesAndConcurrentCallbacks() throws Exception {
    try (var postgres = new PostgreSQLContainer("postgres:17.7-alpine")) {
      postgres.start();
      var data =
          new DriverManagerDataSource(
              postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
      Flyway.configure().dataSource(data).load().migrate();
      var jdbc = new JdbcTemplate(data);
      persistence = new JpaPersistenceFixture(data);
      Path key = temp.resolve("key");
      Files.writeString(key, Base64.getEncoder().encodeToString(new byte[32]));
      try (var store =
          new ActivationCredentialStore(
              new QuizProperties.Encryption("primary", Map.of("primary", key)))) {
        var service =
            new ActivationService(
                persistence.activations,
                persistence.lifecycle,
                persistence.clock,
                persistence.transactions,
                store);
        UUID id = UUID.randomUUID();
        var first =
            service.prepare(
                id, "call", "1", "local", "secret", Map.of("a", List.of("x"), "b", true));
        byte[] nonce =
            jdbc.queryForObject("SELECT secret_nonce FROM activation WHERE id=?", byte[].class, id);
        assertEquals(
            first,
            service.prepare(
                id, "call", "1", "local", "secret", Map.of("b", true, "a", List.of("x"))));
        assertArrayEquals(
            nonce,
            jdbc.queryForObject(
                "SELECT secret_nonce FROM activation WHERE id=?", byte[].class, id));
        assertEquals("secret", service.credential(id, first.generation()));
        assertThrows(
            ActivationService.Conflict.class,
            () -> service.prepare(id, "other", "1", "local", "secret", Map.of()));
        assertThrows(
            ActivationService.Conflict.class,
            () -> service.prepare(id, "call", "2", "local", "secret", Map.of()));
        assertThrows(
            ActivationService.Conflict.class, () -> service.stop(id, "call", "wrong-secret"));
        Path nextKey = temp.resolve("next");
        byte[] keyBytes = new byte[32];
        java.util.Arrays.fill(keyBytes, (byte) 1);
        Files.writeString(nextKey, Base64.getEncoder().encodeToString(keyBytes));
        try (var rotation =
            new ActivationCredentialStore(
                new QuizProperties.Encryption("next", Map.of("primary", key, "next", nextKey)))) {
          var rotated =
              new ActivationService(
                  persistence.activations,
                  persistence.lifecycle,
                  persistence.clock,
                  persistence.transactions,
                  rotation);
          assertEquals("secret", rotated.credential(id, first.generation()));
          assertEquals(
              "next",
              jdbc.queryForObject(
                  "SELECT secret_key_id FROM activation WHERE id=?", String.class, id));
          assertFalse(
              java.util.Arrays.equals(
                  nonce,
                  jdbc.queryForObject(
                      "SELECT secret_nonce FROM activation WHERE id=?", byte[].class, id)));
        }
        try (var nextOnly =
            new ActivationCredentialStore(
                new QuizProperties.Encryption("next", Map.of("next", nextKey)))) {
          assertEquals(
              "secret",
              new ActivationService(
                      persistence.activations,
                      persistence.lifecycle,
                      persistence.clock,
                      persistence.transactions,
                      nextOnly)
                  .credential(id, first.generation()));
        }
        assertTrue(service.connected(id, first.generation()));
        var stopped = service.stop(id, "call", "secret");
        assertEquals(stopped, service.stop(id, "call", "secret"));
        assertFalse(service.connected(id, first.generation()));
        service.disconnected(id, first.generation());
        assertEquals(
            "STOPPED",
            jdbc.queryForObject("SELECT sdk_status FROM activation WHERE id=?", String.class, id));
        assertThrows(
            ActivationService.Conflict.class, () -> service.credential(id, first.generation()));
        UUID tombstone = UUID.randomUUID();
        service.stop(tombstone, "call", "secret");
        assertThrows(
            ActivationService.Conflict.class,
            () -> service.prepare(tombstone, "call", "1", "local", "secret", Map.of()));
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
          for (int attempt = 0; attempt < 20; attempt++) {
            UUID concurrent = UUID.randomUUID();
            var gate = new java.util.concurrent.CyclicBarrier(2);
            var start =
                pool.submit(
                    () -> {
                      gate.await();
                      try {
                        var state =
                            service.prepare(concurrent, "call", "1", "local", "secret", Map.of());
                        service.connected(concurrent, state.generation());
                      } catch (ActivationService.Conflict expected) {
                        assertEquals("ACTIVATION_STOPPED", expected.getMessage());
                      }
                      return true;
                    });
            var stop =
                pool.submit(
                    () -> {
                      gate.await();
                      return service.stop(concurrent, "call", "secret");
                    });
            start.get(10, java.util.concurrent.TimeUnit.SECONDS);
            stop.get(10, java.util.concurrent.TimeUnit.SECONDS);
            assertEquals(
                "STOPPED",
                jdbc.queryForObject(
                    "SELECT status FROM activation WHERE id=?", String.class, concurrent));
          }
        }
        UUID rosterId = UUID.randomUUID();
        service.prepare(rosterId, "call", "1", "local", "secret", Map.of());
        var meet = org.mockito.Mockito.mock(MeetContextClient.class);
        var fence = org.mockito.Mockito.mock(ru.itmo.plugins.quiz.runtime.SingletonFence.class);
        org.mockito.Mockito.when(fence.isRunning()).thenReturn(true);
        var captured = java.time.Instant.now();
        org.mockito.Mockito.when(meet.lifecycle(rosterId, "call", null))
            .thenReturn(new MeetContextClient.Lifecycle("room", "call", "ACTIVE", captured, null));
        org.mockito.Mockito.when(meet.lifecycle(rosterId, "call", "room"))
            .thenReturn(new MeetContextClient.Lifecycle("room", "call", "ACTIVE", captured, null));
        org.mockito.Mockito.when(meet.roster(rosterId, "room", "call"))
            .thenReturn(
                new MeetContextClient.Roster(
                    "room",
                    "call",
                    captured,
                    10,
                    List.of(
                        new MeetContextClient.Member("subject", "b", "moderator"),
                        new MeetContextClient.Member("subject", "a", "speaker"))));
        var reconcile =
            new RosterReconciler(
                meet,
                persistence.activations,
                persistence.members,
                persistence.quizzes,
                persistence.cohorts,
                persistence.lifecycle,
                persistence.clock,
                persistence.transactions,
                fence,
                new ru.itmo.plugins.quiz.application.QuizTimers(
                    persistence.activations,
                    persistence.quizzes,
                    persistence.questions,
                    persistence.cohorts,
                    persistence.audit,
                    persistence.transactions,
                    ru.itmo.plugins.quiz.application.QuizTime.postgres(persistence.clock),
                    ignored -> {},
                    () -> true));
        reconcile.reconcile(rosterId);
        assertEquals(
            1,
            jdbc.queryForObject(
                "SELECT count(*) FROM activation_member WHERE activation_id=?",
                Integer.class,
                rosterId));
        assertEquals(
            "a",
            jdbc.queryForObject(
                "SELECT participant_identity FROM activation_member WHERE activation_id=?",
                String.class,
                rosterId));
        assertEquals(
            "speaker",
            jdbc.queryForObject(
                "SELECT member_role FROM activation_member WHERE activation_id=?",
                String.class,
                rosterId));
        org.mockito.Mockito.when(meet.roster(rosterId, "room", "call"))
            .thenReturn(new MeetContextClient.Roster("room", "call", captured, 9, List.of()));
        reconcile.reconcile(rosterId);
        assertEquals(
            10L,
            jdbc.queryForObject(
                "SELECT roster_version FROM activation WHERE id=?", Long.class, rosterId));
        assertEquals(
            true,
            jdbc.queryForObject(
                "SELECT present FROM activation_member WHERE activation_id=?",
                Boolean.class,
                rosterId));
        org.mockito.Mockito.when(meet.lifecycle(rosterId, "call", "room"))
            .thenThrow(new MeetContextClient.VerificationFailure(503));
        assertThrows(
            MeetContextClient.VerificationFailure.class, () -> reconcile.reconcile(rosterId));
        assertEquals(
            "STARTING",
            jdbc.queryForObject(
                "SELECT status FROM activation WHERE id=?", String.class, rosterId));
        org.mockito.Mockito.doReturn(
                new MeetContextClient.Lifecycle("room", "call", "ENDED", captured, null))
            .when(meet)
            .lifecycle(rosterId, "call", "room");
        reconcile.reconcile(rosterId);
        assertEquals(
            "STOPPED",
            jdbc.queryForObject(
                "SELECT status FROM activation WHERE id=?", String.class, rosterId));

        // Reconstruct services against the same DB: persisted credentials and STOPPED decisions
        // survive.
        var restarted =
            new ActivationService(
                persistence.activations,
                persistence.lifecycle,
                persistence.clock,
                persistence.transactions,
                store);
        assertEquals(stopped, restarted.stop(id, "call", "secret"));
      }
    }
  }
}
