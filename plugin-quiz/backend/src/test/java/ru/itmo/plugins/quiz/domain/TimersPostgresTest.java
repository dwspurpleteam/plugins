package ru.itmo.plugins.quiz.domain;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.nio.file.*;
import java.time.*;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.*;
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
import ru.itmo.plugins.quiz.application.QuizFailure;
import ru.itmo.plugins.quiz.application.QuizQueryService;
import ru.itmo.plugins.quiz.application.QuizTimers;
import ru.itmo.plugins.quiz.configuration.QuizProperties;
import ru.itmo.plugins.quiz.platform.*;
import ru.itmo.plugins.quiz.realtime.MutationNotice;
import ru.itmo.plugins.quiz.runtime.*;

@Tag("postgres")
class TimersPostgresTest {
  @org.junit.jupiter.api.AutoClose JpaPersistenceFixture persistence;
  @TempDir Path temp;

  @Test
  void exactBoundaryDowntimeGlobalClosedWorkerRacesAndNoHistoricalBackfill() throws Exception {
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
        UUID activation = UUID.randomUUID();
        var state = activations.prepare(activation, "call", "1", "local", "secret", Map.of());
        activations.connected(activation, state.generation());
        var principal =
            new LaunchPrincipal(
                activation,
                "call",
                "room",
                "subject",
                "quiz",
                "device",
                "moderator",
                List.of("quiz:read", "quiz:answer", "quiz:manage"),
                Instant.now().plusSeconds(120),
                true);
        activations.authorize(principal);
        Instant start = Instant.parse("2026-01-01T00:00:00Z");
        var clock = new AtomicReference<>(start);
        var notices = new CopyOnWriteArrayList<MutationNotice>();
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
        var receipts =
            new CommandReceiptStore(
                persistence.activations, persistence.receipts, tx, notices::add);
        var author = new QuizAuthoringService(persistence.authoring, tx, receipts);
        var commands =
            new QuizCommandService(
                persistence.activations,
                persistence.quizzes,
                persistence.questions,
                receipts,
                author,
                timers);
        var answers =
            new AnswerService(
                persistence.questions,
                persistence.options,
                persistence.answers,
                persistence.selections,
                persistence.cohorts,
                persistence.quizzes,
                receipts,
                author,
                timers);
        var queries =
            new QuizQueryService(
                persistence.activations,
                persistence.quizzes,
                persistence.questions,
                persistence.options,
                persistence.answers,
                persistence.selections,
                persistence.statistics,
                tx,
                timers);
        jdbc.update(
            "INSERT INTO activation_member VALUES (?,'subject','device','moderator',true,?)",
            activation,
            java.sql.Timestamp.from(start));
        jdbc.update(
            "UPDATE activation SET roster_version=10,roster_observed_at=? WHERE id=?",
            java.sql.Timestamp.from(start),
            activation);
        UUID quiz = create(author, principal, "QUESTION");
        var starting = command(quiz, "START", 0);
        jdbc.update("UPDATE activation SET sdk_status='DEGRADED' WHERE id=?", activation);
        assertEquals(
            503,
            assertThrows(QuizFailure.class, () -> commands.command(principal, starting)).status());
        assertEquals(
            0,
            jdbc.queryForObject(
                "SELECT count(*) FROM command_receipt WHERE request_id=?",
                Integer.class,
                UUID.fromString((String) starting.get("requestId"))));
        jdbc.update("UPDATE activation SET sdk_status='CONNECTED' WHERE id=?", activation);
        commands.command(principal, starting);
        UUID first = current(jdbc, quiz);
        UUID option = option(jdbc, first);
        var accepted = answer(quiz, first, option, 0);
        clock.set(start.plusSeconds(10).minusNanos(1000));
        assertEquals(1, answers.answer(principal, accepted).get("answerRevision"));
        clock.set(start.plusSeconds(10));
        var late = answer(quiz, first, option, 1);
        assertEquals(
            "QUESTION_CLOSED",
            assertThrows(QuizFailure.class, () -> answers.answer(principal, late)).getMessage());
        assertEquals(
            "DEADLINE",
            jdbc.queryForObject(
                "SELECT close_reason FROM question WHERE id=?", String.class, first));
        assertEquals(
            start.plusSeconds(10),
            jdbc.queryForObject(
                    "SELECT closed_at FROM question WHERE id=?", java.sql.Timestamp.class, first)
                .toInstant());
        UUID second = current(jdbc, quiz);
        assertNotEquals(first, second);
        assertEquals(
            start.plusSeconds(20),
            jdbc.queryForObject(
                    "SELECT deadline FROM question WHERE id=?", java.sql.Timestamp.class, second)
                .toInstant());
        var rejoined =
            new LaunchPrincipal(
                activation,
                "call",
                "room",
                "subject",
                "quiz",
                "new-device",
                "moderator",
                principal.permissions(),
                principal.expiresAt(),
                true);
        assertEquals(1, answers.answer(rejoined, accepted).get("answerRevision"));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM answer", Integer.class));
        clock.set(start.plusSeconds(35));
        var meet = mock(MeetContextClient.class);
        var fence = mock(SingletonFence.class);
        when(fence.isRunning()).thenReturn(true);
        when(meet.lifecycle(principal.activationId(), "call", "room"))
            .thenReturn(
                new MeetContextClient.Lifecycle("room", "call", "ACTIVE", clock.get(), null));
        when(meet.roster(principal.activationId(), "room", "call"))
            .thenReturn(
                new MeetContextClient.Roster(
                    "room",
                    "call",
                    clock.get(),
                    11,
                    List.of(
                        new MeetContextClient.Member("subject", "new-device", "moderator"),
                        new MeetContextClient.Member("new-join", "guest-device", "speaker"))));
        new RosterReconciler(
                meet,
                persistence.activations,
                persistence.members,
                persistence.quizzes,
                persistence.cohorts,
                persistence.lifecycle,
                persistence.clock,
                tx,
                fence,
                timers)
            .reconcile(activation);
        assertEquals(
            "COMPLETED",
            jdbc.queryForObject("SELECT state FROM quiz WHERE id=?", String.class, quiz));
        assertEquals(
            start.plusSeconds(30),
            jdbc.queryForObject(
                    "SELECT completed_at FROM quiz WHERE id=?", java.sql.Timestamp.class, quiz)
                .toInstant());
        assertEquals(
            0,
            jdbc.queryForObject(
                "SELECT count(*) FROM question_participant WHERE subject_id='new-join'",
                Integer.class));
        assertEquals(
            2,
            jdbc.queryForObject(
                "SELECT count(*) FROM question WHERE quiz_id=? AND"
                    + " cohort_basis='RECOVERY_LAST_KNOWN'",
                Integer.class,
                quiz));
        long version =
            jdbc.queryForObject("SELECT control_version FROM quiz WHERE id=?", Long.class, quiz);
        timers.catchUp(principal);
        assertEquals(
            version,
            jdbc.queryForObject("SELECT control_version FROM quiz WHERE id=?", Long.class, quiz));
        assertEquals(
            "QUESTION_CLOSED",
            assertThrows(QuizFailure.class, () -> answers.answer(principal, late)).getMessage());
        assertEquals(3, queries.history(rejoined, quiz, null, 20).items().size());

        clock.set(start.plusSeconds(100));
        UUID global = create(author, principal, "GLOBAL");
        commands.command(principal, command(global, "START", 0));
        clock.set(start.plusSeconds(101));
        commands.command(principal, command(global, "CLOSE_QUESTION", 1));
        clock.set(start.plusSeconds(105));
        commands.command(principal, command(global, "NEXT_QUESTION", 2));
        assertEquals(
            start.plusSeconds(110),
            jdbc.queryForObject(
                    "SELECT quiz_deadline FROM quiz WHERE id=?", java.sql.Timestamp.class, global)
                .toInstant());
        clock.set(start.plusSeconds(106));
        commands.command(principal, command(global, "CLOSE_QUESTION", 3));
        clock.set(start.plusSeconds(110));
        var globalLate =
            answer(global, current(jdbc, global), option(jdbc, current(jdbc, global)), 0);
        assertEquals(
            "QUIZ_NOT_RUNNING",
            assertThrows(QuizFailure.class, () -> answers.answer(principal, globalLate))
                .getMessage());
        assertEquals(
            "TIME_EXPIRED",
            jdbc.queryForObject("SELECT end_reason FROM quiz WHERE id=?", String.class, global));
        assertEquals(
            1,
            jdbc.queryForObject(
                "SELECT count(*) FROM question WHERE quiz_id=? AND state='NOT_OPENED'",
                Integer.class,
                global));

        clock.set(start.plusSeconds(200));
        UUID paused = create(author, principal, "QUESTION");
        commands.command(principal, command(paused, "START", 0));
        clock.set(start.plusSeconds(201));
        commands.command(principal, command(paused, "CLOSE_QUESTION", 1));
        clock.set(start.plusSeconds(10000));
        timers.catchUp(principal);
        assertEquals(
            "RUNNING",
            jdbc.queryForObject("SELECT state FROM quiz WHERE id=?", String.class, paused));
        commands.command(principal, command(paused, "NEXT_QUESTION", 2));
        assertEquals(
            start.plusSeconds(10010),
            jdbc.queryForObject(
                    "SELECT deadline FROM question WHERE id=?",
                    java.sql.Timestamp.class,
                    current(jdbc, paused))
                .toInstant());
        commands.command(principal, command(paused, "FINISH", 3));

        clock.set(start.plusSeconds(20000));
        UUID waiting = create(author, principal, "QUESTION");
        commands.command(principal, command(waiting, "START", 0));
        UUID waitingQuestion = current(jdbc, waiting);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
          var locked = new CountDownLatch(1);
          var release = new CountDownLatch(1);
          var blocker =
              pool.submit(
                  () ->
                      tx.executeWithoutResult(
                          status -> {
                            jdbc.queryForMap(
                                "SELECT id FROM activation WHERE id=? FOR UPDATE", activation);
                            locked.countDown();
                            try {
                              release.await(5, TimeUnit.SECONDS);
                            } catch (InterruptedException e) {
                              Thread.currentThread().interrupt();
                              throw new IllegalStateException();
                            }
                          }));
          locked.await(3, TimeUnit.SECONDS);
          clock.set(start.plusSeconds(20009));
          var pending =
              pool.submit(
                  () -> {
                    try {
                      answers.answer(
                          principal,
                          answer(waiting, waitingQuestion, option(jdbc, waitingQuestion), 0));
                      return "ACCEPTED";
                    } catch (QuizFailure failure) {
                      return failure.getMessage();
                    }
                  });
          org.awaitility.Awaitility.await()
              .atMost(Duration.ofSeconds(3))
              .until(
                  () ->
                      jdbc.queryForObject(
                              "SELECT count(*) FROM pg_stat_activity WHERE wait_event_type='Lock'"
                                  + " AND query LIKE '%activation%'",
                              Integer.class)
                          > 0);
          clock.set(start.plusSeconds(20010));
          release.countDown();
          blocker.get(5, TimeUnit.SECONDS);
          assertEquals("QUESTION_CLOSED", pending.get(5, TimeUnit.SECONDS));
          assertEquals(
              0,
              jdbc.queryForObject(
                  "SELECT count(*) FROM answer WHERE question_id=?",
                  Integer.class,
                  waitingQuestion));
        }
        commands.command(principal, command(waiting, "FINISH", 2));

        clock.set(start.plusSeconds(30000));
        UUID workerQuiz = create(author, principal, "QUESTION");
        commands.command(principal, command(workerQuiz, "START", 0));
        {
          var meters = new io.micrometer.core.instrument.simple.SimpleMeterRegistry();
          var worker = new DeadlineWorker(persistence.deadlines, timers, fence, meters);
          clock.set(start.plusSeconds(30010));
          worker.start();
          try {
            org.awaitility.Awaitility.await()
                .atMost(Duration.ofSeconds(5))
                .until(
                    () ->
                        jdbc.queryForObject(
                                "SELECT control_version FROM quiz WHERE id=?",
                                Long.class,
                                workerQuiz)
                            == 2L);
            clock.set(start.plusSeconds(30020));
            try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
              var a = pool.submit(() -> timers.catchUp(principal));
              var b = pool.submit(worker::sweep);
              a.get(5, TimeUnit.SECONDS);
              b.get(5, TimeUnit.SECONDS);
            }
            assertEquals(
                3L,
                jdbc.queryForObject(
                    "SELECT control_version FROM quiz WHERE id=?", Long.class, workerQuiz));
            clock.set(start.plusSeconds(30030));
            org.awaitility.Awaitility.await()
                .atMost(Duration.ofSeconds(5))
                .until(
                    () ->
                        "COMPLETED"
                            .equals(
                                jdbc.queryForObject(
                                    "SELECT state FROM quiz WHERE id=?",
                                    String.class,
                                    workerQuiz)));
          } finally {
            worker.stop();
            meters.close();
          }
        }
        clock.set(start.plusSeconds(40000));
        UUID raced = create(author, principal, "QUESTION");
        commands.command(principal, command(raced, "START", 0));
        clock.set(start.plusSeconds(40010));
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
          var gate = new CyclicBarrier(2);
          var worker =
              pool.submit(
                  () -> {
                    gate.await();
                    timers.catchUp(principal);
                    return true;
                  });
          var closer =
              pool.submit(
                  () -> {
                    gate.await();
                    try {
                      commands.command(principal, command(raced, "CLOSE_QUESTION", 1));
                      return "CLOSED";
                    } catch (QuizFailure failure) {
                      return failure.getMessage();
                    }
                  });
          worker.get(5, TimeUnit.SECONDS);
          assertEquals("CONTROL_VERSION_CONFLICT", closer.get(5, TimeUnit.SECONDS));
          assertEquals(
              2L,
              jdbc.queryForObject(
                  "SELECT control_version FROM quiz WHERE id=?", Long.class, raced));
          assertEquals(
              1,
              jdbc.queryForObject(
                  "SELECT count(*) FROM question WHERE quiz_id=? AND state='CLOSED' AND"
                      + " close_reason='DEADLINE'",
                  Integer.class,
                  raced));
        }
        assertTrue(notices.size() > 10);
      }
    }
  }

  private static UUID create(QuizAuthoringService author, LaunchPrincipal p, String mode) {
    var question =
        Map.of(
            "text",
            "Q",
            "choiceType",
            "SINGLE",
            "options",
            List.of(Map.of("text", "A", "correct", true), Map.of("text", "B")));
    var definition =
        Map.of(
            "title",
            "Timed",
            "questions",
            List.of(question, question, question),
            "rules",
            Map.of(
                "timerMode",
                mode,
                "seconds",
                10,
                "allowChange",
                true,
                "revealPolicy",
                "AFTER_QUESTION"));
    return UUID.fromString(
        (String)
            author
                .create(
                    p,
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
  }

  private static UUID current(JdbcTemplate jdbc, UUID quiz) {
    return jdbc.queryForObject("SELECT current_question_id FROM quiz WHERE id=?", UUID.class, quiz);
  }

  private static UUID option(JdbcTemplate jdbc, UUID question) {
    return jdbc.queryForObject(
        "SELECT id FROM question_option WHERE question_id=? ORDER BY ordinal LIMIT 1",
        UUID.class,
        question);
  }

  private static Map<String, Object> command(UUID quiz, String type, int version) {
    return Map.of(
        "requestId",
        id(),
        "quizId",
        quiz.toString(),
        "type",
        type,
        "expectedControlVersion",
        version);
  }

  private static Map<String, Object> answer(UUID quiz, UUID question, UUID option, int revision) {
    return Map.of(
        "requestId",
        id(),
        "quizId",
        quiz.toString(),
        "questionId",
        question.toString(),
        "optionIds",
        List.of(option.toString()),
        "expectedAnswerRevision",
        revision);
  }

  private static String id() {
    return UUID.randomUUID().toString();
  }
}
