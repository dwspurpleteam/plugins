package ru.itmo.plugins.quiz.platform;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.nio.file.*;
import java.time.*;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.testcontainers.postgresql.PostgreSQLContainer;
import ru.itmo.plugins.quiz.JpaPersistenceFixture;
import ru.itmo.plugins.quiz.application.AnswerService;
import ru.itmo.plugins.quiz.application.CommandReceiptStore;
import ru.itmo.plugins.quiz.application.QuizAuthoringService;
import ru.itmo.plugins.quiz.application.QuizCommandService;
import ru.itmo.plugins.quiz.application.QuizTimers;
import ru.itmo.plugins.quiz.application.TemplateService;
import ru.itmo.plugins.quiz.configuration.QuizProperties;
import ru.itmo.plugins.quiz.runtime.SingletonFence;

@Tag("postgres")
class LifecycleMaintenancePostgresTest {
  @org.junit.jupiter.api.AutoClose JpaPersistenceFixture persistence;
  @TempDir Path temp;

  @Test
  void stoppedNullRoomOutageImmutableConfirmationBatchedRetentionAndLibrarySurvival()
      throws Exception {
    try (var pg = new PostgreSQLContainer("postgres:17.7-alpine")) {
      pg.start();
      var source = new DriverManagerDataSource(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword());
      Flyway.configure().dataSource(source).load().migrate();
      var jdbc = new JdbcTemplate(source);
      persistence = new JpaPersistenceFixture(source);
      var tx = persistence.transactions;
      Path key = temp.resolve("key");
      Files.writeString(key, Base64.getEncoder().encodeToString(new byte[32]));
      try (var store =
          new ActivationCredentialStore(new QuizProperties.Encryption("key", Map.of("key", key)))) {
        var activations =
            new ActivationService(
                persistence.activations, persistence.lifecycle, persistence.clock, tx, store);
        UUID active = UUID.randomUUID();
        var state = activations.prepare(active, "live-call", "1", "local", "secret", Map.of());
        activations.connected(active, state.generation());
        var principal =
            new LaunchPrincipal(
                active,
                "live-call",
                "room",
                "subject",
                "quiz",
                "device",
                "moderator",
                List.of("quiz:read", "quiz:answer", "quiz:manage"),
                Instant.now().plusSeconds(120),
                true);
        activations.authorize(principal);
        var clock = new AtomicReference<>(Instant.parse("2026-01-01T00:00:00Z"));
        var notices = new ArrayList<ru.itmo.plugins.quiz.realtime.MutationNotice>();
        var closed = new ArrayList<UUID>();
        var receipts = new CommandReceiptStore(persistence.activations, persistence.receipts, tx);
        var timers =
            new QuizTimers(
                persistence.activations,
                persistence.quizzes,
                persistence.questions,
                persistence.cohorts,
                persistence.audit,
                tx,
                clock::get,
                notices::add,
                () -> true);
        var author = new QuizAuthoringService(persistence.authoring, tx, receipts);
        var question =
            Map.of(
                "text",
                "Q",
                "choiceType",
                "SINGLE",
                "options",
                List.of(Map.of("text", "A", "correct", true), Map.of("text", "B")));
        var definition = Map.of("title", "Q", "questions", List.of(question));
        UUID quiz =
            UUID.fromString(
                (String)
                    author
                        .create(
                            principal,
                            Map.of(
                                "requestId",
                                id(),
                                "format",
                                "authoring-v1",
                                "saveAs",
                                "READY",
                                "definition",
                                definition))
                        .get("quizId"));
        new QuizCommandService(
                persistence.activations,
                persistence.quizzes,
                persistence.questions,
                receipts,
                author,
                timers)
            .command(
                principal,
                Map.of(
                    "requestId",
                    id(),
                    "quizId",
                    quiz.toString(),
                    "type",
                    "START",
                    "expectedControlVersion",
                    0));
        UUID q =
            jdbc.queryForObject(
                "SELECT current_question_id FROM quiz WHERE id=?", UUID.class, quiz);
        UUID o =
            jdbc.queryForObject(
                "SELECT id FROM question_option WHERE question_id=? ORDER BY ordinal LIMIT 1",
                UUID.class,
                q);
        var answerRequest =
            Map.<String, Object>of(
                "requestId",
                id(),
                "quizId",
                quiz.toString(),
                "questionId",
                q.toString(),
                "optionIds",
                List.of(o.toString()),
                "expectedAnswerRevision",
                0);
        new AnswerService(
                persistence.questions,
                persistence.options,
                persistence.answers,
                persistence.selections,
                persistence.cohorts,
                persistence.quizzes,
                receipts,
                author,
                timers)
            .answer(principal, answerRequest);
        new TemplateService(persistence.templates, persistence.clock, tx, receipts)
            .create(
                principal,
                Map.of(
                    "requestId",
                    id(),
                    "format",
                    "authoring-v1",
                    "saveAs",
                    "READY",
                    "definition",
                    definition));
        var meet = mock(MeetContextClient.class);
        var fence = mock(SingletonFence.class);
        when(fence.isRunning()).thenReturn(true);
        var maintenance =
            new CallLifecycleMaintenance(
                persistence.activations,
                persistence.lifecycle,
                tx,
                meet,
                clock::get,
                fence,
                notices::add,
                closed::add);
        when(meet.lifecycle(active, "live-call", "room"))
            .thenReturn(
                new MeetContextClient.Lifecycle("room", "live-call", "ACTIVE", clock.get(), null));
        jdbc.update(
            "UPDATE activation SET created_at=? WHERE id=?",
            java.sql.Timestamp.from(clock.get().minus(Duration.ofDays(30))),
            active);
        assertTrue(maintenance.due(32).contains(active));
        maintenance.observe(active);
        assertFalse(maintenance.due(32).contains(active));
        assertEquals(0, maintenance.purge(32));
        UUID tombstone = UUID.randomUUID();
        activations.stop(tombstone, "unknown-room", "stop-secret");
        doThrow(new MeetContextClient.VerificationFailure(503))
            .when(meet)
            .lifecycle(tombstone, "unknown-room", null);
        assertThrows(
            MeetContextClient.VerificationFailure.class, () -> maintenance.observe(tombstone));
        jdbc.update(
            "UPDATE activation SET stopped_at=? WHERE id=?",
            java.sql.Timestamp.from(clock.get().minus(Duration.ofDays(60))),
            tombstone);
        assertEquals(0, maintenance.purge(32));
        assertNull(
            jdbc.queryForObject(
                "SELECT call_end_confirmed_at FROM activation WHERE id=?",
                java.sql.Timestamp.class,
                tombstone));
        clock.set(clock.get().plusSeconds(60));
        assertTrue(maintenance.due(32).contains(tombstone));
        // Recreate coordinator, proving that STOPPED polling is based on durable rows rather than
        // SDK memory.
        var restarted =
            new CallLifecycleMaintenance(
                persistence.activations,
                persistence.lifecycle,
                tx,
                meet,
                clock::get,
                fence,
                notices::add,
                closed::add);
        doReturn(
                new MeetContextClient.Lifecycle(
                    null, "unknown-room", "ENDED", clock.get().minus(Duration.ofDays(2)), null))
            .when(meet)
            .lifecycle(tombstone, "unknown-room", null);
        restarted.observe(tombstone);
        Instant anchor =
            jdbc.queryForObject(
                    "SELECT call_end_confirmed_at FROM activation WHERE id=?",
                    java.sql.Timestamp.class,
                    tombstone)
                .toInstant();
        assertEquals(clock.get(), anchor);
        doReturn(new MeetContextClient.Lifecycle("room", "live-call", "ENDED", clock.get(), null))
            .when(meet)
            .lifecycle(active, "live-call", "room");
        restarted.observe(active);
        assertEquals(
            "CANCELLED",
            jdbc.queryForObject("SELECT state FROM quiz WHERE id=?", String.class, quiz));
        assertEquals(
            "CALL_ENDED",
            jdbc.queryForObject("SELECT close_reason FROM question WHERE id=?", String.class, q));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM answer", Integer.class));
        assertTrue(jdbc.queryForObject("SELECT count(*) FROM command_receipt", Integer.class) > 2);
        assertTrue(closed.contains(active));
        clock.set(anchor.plus(Duration.ofHours(24)).minusNanos(1000));
        assertEquals(0, restarted.purge(32));
        restarted.observe(tombstone);
        assertEquals(
            anchor,
            jdbc.queryForObject(
                    "SELECT call_end_confirmed_at FROM activation WHERE id=?",
                    java.sql.Timestamp.class,
                    tombstone)
                .toInstant());
        UUID unknown = UUID.randomUUID();
        activations.stop(unknown, "still-unknown", "another-secret");
        clock.set(anchor.plus(Duration.ofHours(24)));
        assertEquals(1, restarted.purge(1));
        assertEquals(1, restarted.purge(32));
        assertEquals(0, restarted.purge(32));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM activation", Integer.class));
        assertEquals(unknown, jdbc.queryForObject("SELECT id FROM activation", UUID.class));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM answer", Integer.class));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM command_receipt", Integer.class));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM quiz_template", Integer.class));
        when(fence.isRunning()).thenReturn(false);
        assertTrue(restarted.due(32).isEmpty());
        assertEquals(0, restarted.purge(32));
      }
    }
  }

  private static String id() {
    return UUID.randomUUID().toString();
  }
}
