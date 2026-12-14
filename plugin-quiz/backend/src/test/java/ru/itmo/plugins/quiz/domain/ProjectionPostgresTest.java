package ru.itmo.plugins.quiz.domain;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.*;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.testcontainers.postgresql.PostgreSQLContainer;
import ru.itmo.plugins.quiz.JpaPersistenceFixture;
import ru.itmo.plugins.quiz.application.AnswerService;
import ru.itmo.plugins.quiz.application.CommandReceiptStore;
import ru.itmo.plugins.quiz.application.Grading;
import ru.itmo.plugins.quiz.application.QuizAuthoringService;
import ru.itmo.plugins.quiz.application.QuizCommandService;
import ru.itmo.plugins.quiz.application.QuizFailure;
import ru.itmo.plugins.quiz.application.QuizQueryService;
import ru.itmo.plugins.quiz.application.QuizTime;
import ru.itmo.plugins.quiz.application.QuizTimers;
import ru.itmo.plugins.quiz.application.QuizViews.*;
import ru.itmo.plugins.quiz.configuration.QuizProperties;
import ru.itmo.plugins.quiz.platform.*;
import tools.jackson.databind.json.JsonMapper;

@Tag("postgres")
class ProjectionPostgresTest {
  @org.junit.jupiter.api.AutoClose JpaPersistenceFixture persistence;
  @TempDir Path temp;

  @Test
  void roleRevealMatrixHistoryResultsAndPrivateVersions() throws Exception {
    try (var postgres = new PostgreSQLContainer("postgres:17.7-alpine")) {
      postgres.start();
      var data =
          new DriverManagerDataSource(
              postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
      Flyway.configure().dataSource(data).load().migrate();
      var jdbc = new JdbcTemplate(data);
      persistence = new JpaPersistenceFixture(data);
      var tx = persistence.transactions;
      Path key = temp.resolve("key");
      Files.writeString(key, Base64.getEncoder().encodeToString(new byte[32]));
      try (var credentials =
          new ActivationCredentialStore(new QuizProperties.Encryption("key", Map.of("key", key)))) {
        var activations =
            new ActivationService(
                persistence.activations, persistence.lifecycle, persistence.clock, tx, credentials);
        UUID activation = UUID.randomUUID();
        var started = activations.prepare(activation, "call", "1", "local", "secret", Map.of());
        activations.connected(activation, started.generation());
        var moderator =
            new LaunchPrincipal(
                activation,
                "call",
                "room",
                "moderator",
                "quiz",
                "device-m",
                "moderator",
                List.of("quiz:read", "quiz:answer", "quiz:manage"),
                Instant.now().plusSeconds(120),
                true);
        activations.authorize(moderator);
        var participant =
            new LaunchPrincipal(
                activation,
                "call",
                "room",
                "own",
                "quiz",
                "device-p",
                "speaker",
                List.of("quiz:read", "quiz:answer"),
                Instant.now().plusSeconds(120),
                true);
        var receipts = new CommandReceiptStore(persistence.activations, persistence.receipts, tx);
        var author = new QuizAuthoringService(persistence.authoring, tx, receipts);
        var timers =
            new QuizTimers(
                persistence.activations,
                persistence.quizzes,
                persistence.questions,
                persistence.cohorts,
                persistence.audit,
                tx,
                QuizTime.postgres(persistence.clock),
                ignored -> {},
                () -> true);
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
        var empty = (ParticipantSnapshot) queries.state(participant, null);
        assertNull(empty.quiz());
        assertEquals(0, empty.viewVersion().controlVersion());
        for (String reveal : List.of("AFTER_QUESTION", "AFTER_QUIZ", "NEVER")) {
          var definition =
              Map.of(
                  "title",
                  "Quiz",
                  "questions",
                  List.of(
                      Map.of(
                          "text",
                          "Current",
                          "choiceType",
                          "MULTIPLE",
                          "options",
                          List.of(
                              Map.of("text", "A", "correct", true),
                              Map.of("text", "B", "correct", true),
                              Map.of("text", "C"))),
                      Map.of(
                          "text",
                          "FUTURE_SENTINEL",
                          "choiceType",
                          "SINGLE",
                          "options",
                          List.of(Map.of("text", "X"), Map.of("text", "Y")))),
                  "rules",
                  Map.of("timerMode", "MANUAL", "allowChange", true, "revealPolicy", reveal));
          UUID quiz =
              UUID.fromString(
                  (String)
                      author
                          .create(
                              moderator,
                              Map.of(
                                  "requestId",
                                  id(),
                                  "format",
                                  "authoring-v1",
                                  "definition",
                                  definition,
                                  "saveAs",
                                  "READY"))
                          .get("quizId"));
          var waiting = (ParticipantSnapshot) queries.state(participant, quiz);
          assertNull(waiting.currentQuestion());
          assertFalse(
              JsonMapper.builder().build().writeValueAsString(waiting).contains("FUTURE_SENTINEL"));
          commands.command(moderator, command(quiz, "START", 0));
          var open = (ParticipantSnapshot) queries.state(participant, quiz);
          String question = open.currentQuestion().id();
          String option = open.currentQuestion().options().getFirst().id();
          assertNull(open.feedback());
          assertEquals(List.of("ANSWER"), open.allowedActions());
          var accepted =
              answers.answer(
                  participant,
                  Map.of(
                      "requestId",
                      id(),
                      "quizId",
                      quiz.toString(),
                      "questionId",
                      question,
                      "optionIds",
                      List.of(option),
                      "expectedAnswerRevision",
                      0));
          var own = (ParticipantSnapshot) queries.state(participant, quiz);
          assertEquals(1, own.ownAnswer().revision());
          assertNull(own.feedback());
          var modBefore = (ModeratorSnapshot) queries.state(moderator, quiz);
          assertNotNull(modBefore.feedback());
          var second =
              new LaunchPrincipal(
                  activation,
                  "call",
                  "room",
                  "other",
                  "quiz",
                  "other-device",
                  "speaker",
                  participant.permissions(),
                  Instant.now().plusSeconds(120),
                  true);
          answers.answer(
              second,
              Map.of(
                  "requestId",
                  id(),
                  "quizId",
                  quiz.toString(),
                  "questionId",
                  question,
                  "optionIds",
                  List.of(option),
                  "expectedAnswerRevision",
                  0));
          var ownAfter = (ParticipantSnapshot) queries.state(participant, quiz);
          assertEquals(own.viewVersion(), ownAfter.viewVersion());
          var modAfter = (ModeratorSnapshot) queries.state(moderator, quiz);
          assertTrue(modAfter.stateVersion() > modBefore.stateVersion());
          assertEquals(2L, modAfter.moderatorStats().get("answeredCount"));
          assertEquals(2L, modAfter.moderatorStats().get("partialCount"));
          String raw = JsonMapper.builder().build().writeValueAsString(ownAfter);
          for (String forbidden :
              List.of(
                  "stateVersion",
                  "moderatorStats",
                  "roster",
                  "platformStatus",
                  "other-device",
                  "FUTURE_SENTINEL",
                  "is_correct",
                  "correctOptionIds",
                  "optionCounts")) assertFalse(raw.contains(forbidden), forbidden);
          assertEquals(
              "RESULTS_NOT_AVAILABLE",
              assertThrows(QuizFailure.class, () -> queries.results(participant, quiz, null))
                  .getMessage());
          commands.command(moderator, command(quiz, "CLOSE_QUESTION", 1));
          var closed = (ParticipantSnapshot) queries.state(participant, quiz);
          if ("AFTER_QUESTION".equals(reveal)) {
            assertEquals("PARTIAL", closed.feedback().status());
            assertEquals(2, closed.feedback().correctOptionIds().size());
          } else assertNull(closed.feedback());
          assertEquals(1, closed.feedbackHistory().size());
          assertEquals(1, queries.history(participant, quiz, null, 20).items().size());
          assertTrue(queries.history(participant, quiz, 1, 20).items().isEmpty());
          commands.command(moderator, command(quiz, "FINISH", 2));
          var complete = (ParticipantSnapshot) queries.state(participant, quiz);
          @SuppressWarnings("unchecked")
          var result = (Map<String, Object>) queries.results(participant, quiz, null);
          if ("NEVER".equals(reveal)) {
            assertNull(complete.feedback());
            assertEquals(Map.of("hidden", true), result);
          } else {
            assertEquals("PARTIAL", complete.feedback().status());
            assertEquals(1L, result.get("denominator"));
            assertEquals(0, result.get("percentage"));
          }
          @SuppressWarnings("unchecked")
          var summary =
              (Map<String, Object>) queries.results(moderator, quiz, UUID.fromString(question));
          assertEquals(2L, summary.get("gradedOpportunityCount"));
          assertEquals(0, summary.get("percentage"));
          assertNotNull(summary.get("questionDetail"));
          assertEquals(
              404,
              assertThrows(
                      QuizFailure.class,
                      () -> queries.results(participant, quiz, UUID.randomUUID()))
                  .status());
          assertEquals(
              accepted.get("answerRevision"),
              answers
                  .answer(
                      participant,
                      Map.of(
                          "requestId",
                          accepted.get("requestId"),
                          "quizId",
                          quiz.toString(),
                          "questionId",
                          question,
                          "optionIds",
                          List.of(option),
                          "expectedAnswerRevision",
                          0))
                  .get("answerRevision"));
        }
        var graded =
            Map.of(
                "text",
                "Graded",
                "choiceType",
                "SINGLE",
                "options",
                List.of(Map.of("text", "A", "correct", true), Map.of("text", "B")));
        var ungraded =
            Map.of(
                "text",
                "Ungraded",
                "choiceType",
                "SINGLE",
                "options",
                List.of(Map.of("text", "X"), Map.of("text", "Y")));
        var historyDefinition =
            Map.of(
                "title",
                "History",
                "questions",
                List.of(graded, ungraded, graded, graded, graded, graded, graded),
                "rules",
                Map.of(
                    "timerMode", "MANUAL", "allowChange", true, "revealPolicy", "AFTER_QUESTION"));
        UUID historyQuiz =
            UUID.fromString(
                (String)
                    author
                        .create(
                            moderator,
                            Map.of(
                                "requestId",
                                id(),
                                "format",
                                "authoring-v1",
                                "saveAs",
                                "READY",
                                "definition",
                                historyDefinition))
                        .get("quizId"));
        commands.command(moderator, command(historyQuiz, "START", 0));
        for (int index = 0; index < 7; index++) {
          var current = (ParticipantSnapshot) queries.state(participant, historyQuiz);
          if (index < 2) {
            var input =
                Map.<String, Object>of(
                    "requestId",
                    id(),
                    "quizId",
                    historyQuiz.toString(),
                    "questionId",
                    current.currentQuestion().id(),
                    "optionIds",
                    List.of(current.currentQuestion().options().getFirst().id()),
                    "expectedAnswerRevision",
                    0);
            var foreign = new HashMap<>(input);
            foreign.put("requestId", id());
            foreign.put("optionIds", List.of(UUID.randomUUID().toString()));
            assertEquals(
                422,
                assertThrows(QuizFailure.class, () -> answers.answer(participant, foreign))
                    .status());
            answers.answer(participant, input);
          }
          commands.command(moderator, command(historyQuiz, "CLOSE_QUESTION", 1 + index * 2));
          if (index == 5) {
            var page = (ParticipantSnapshot) queries.state(participant, historyQuiz);
            assertEquals(5, page.feedbackHistory().size());
            assertTrue(page.historyPage().hasMore());
            assertEquals(2, page.historyPage().nextBeforeOrdinal());
            assertEquals(1, queries.history(participant, historyQuiz, 2, 20).items().size());
          }
          if (index < 6)
            commands.command(moderator, command(historyQuiz, "NEXT_QUESTION", 2 + index * 2));
        }
        commands.command(moderator, command(historyQuiz, "FINISH", 14));
        @SuppressWarnings("unchecked")
        var personal = (Map<String, Object>) queries.results(participant, historyQuiz, null);
        assertEquals(6L, personal.get("denominator"));
        assertEquals(17, personal.get("percentage"));
        assertEquals(1L, personal.get("ungradedCount"));
        assertEquals(5L, personal.get("unansweredCount"));
        UUID noKey =
            jdbc.queryForObject(
                "SELECT id FROM question WHERE quiz_id=? AND ordinal=1", UUID.class, historyQuiz);
        @SuppressWarnings("unchecked")
        var modResults = (Map<String, Object>) queries.results(moderator, historyQuiz, noKey);
        @SuppressWarnings("unchecked")
        var questionStats =
            (Map<String, Object>) ((Map<?, ?>) modResults.get("questionDetail")).get("stats");
        assertNull(questionStats.get("correctCount"));
        assertEquals(1L, questionStats.get("ungradedCount"));
        UUID cancelled =
            UUID.fromString(
                (String)
                    author
                        .create(
                            moderator,
                            Map.of(
                                "requestId",
                                id(),
                                "format",
                                "authoring-v1",
                                "saveAs",
                                "READY",
                                "definition",
                                historyDefinition))
                        .get("quizId"));
        commands.command(moderator, command(cancelled, "START", 0));
        commands.command(moderator, command(cancelled, "CLOSE_QUESTION", 1));
        commands.command(moderator, command(cancelled, "NEXT_QUESTION", 2));
        tx.executeWithoutResult(
            status -> {
              jdbc.queryForMap("SELECT id FROM activation WHERE id=? FOR UPDATE", activation);
              ActivationService.cancelQuizzes(
                  persistence.lifecycle, activation, "ACTIVATION_STOPPED");
            });
        var cancelledView = (ParticipantSnapshot) queries.state(participant, cancelled);
        assertNull(cancelledView.feedback());
        assertNotNull(cancelledView.feedbackHistory().get(1).feedback());
        assertNull(cancelledView.feedbackHistory().getFirst().feedback());
        assertEquals(Map.of("hidden", true), cancelledView.personalResult());
        assertEquals(
            404,
            assertThrows(QuizFailure.class, () -> queries.state(participant, UUID.randomUUID()))
                .status());
        assertEquals(
            422,
            assertThrows(
                    QuizFailure.class,
                    () -> queries.history(participant, UUID.randomUUID(), null, 21))
                .status());
      }
    }
  }

  private static String id() {
    return UUID.randomUUID().toString();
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

  @Test
  void exactPartialUngradedAndHalfUp() {
    assertEquals("CORRECT", Grading.grade(Set.of(1, 2), Set.of(2, 1)));
    assertEquals("PARTIAL", Grading.grade(Set.of(1, 2), Set.of(1, 3)));
    assertEquals("INCORRECT", Grading.grade(Set.of(1, 2), Set.of(3)));
    assertEquals("UNANSWERED", Grading.grade(Set.of(1), Set.of()));
    assertEquals("UNGRADED", Grading.grade(Set.of(), Set.of(1)));
    assertEquals(13, Grading.percentage(1, 8));
    assertNull(Grading.percentage(0, 0));
  }
}
