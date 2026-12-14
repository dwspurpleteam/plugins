package ru.itmo.plugins.quiz.domain;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import ru.itmo.plugins.quiz.JpaPersistenceFixture;
import ru.itmo.plugins.quiz.application.AnswerService;
import ru.itmo.plugins.quiz.application.CommandReceiptStore;
import ru.itmo.plugins.quiz.application.QuizAuthoringService;
import ru.itmo.plugins.quiz.application.QuizCommandService;
import ru.itmo.plugins.quiz.application.QuizFailure;
import ru.itmo.plugins.quiz.application.QuizTime;
import ru.itmo.plugins.quiz.application.QuizTimers;
import ru.itmo.plugins.quiz.application.TemplateService;
import ru.itmo.plugins.quiz.configuration.QuizProperties;
import ru.itmo.plugins.quiz.platform.*;
import tools.jackson.databind.json.JsonMapper;

@Tag("postgres")
class AuthoringPostgresTest {
  @org.junit.jupiter.api.AutoClose JpaPersistenceFixture persistence;
  @TempDir Path temp;

  @Test
  void draftReadyIdempotencyOwnershipAndTemplateSnapshotsAreDurable() throws Exception {
    try (var postgres = new PostgreSQLContainer("postgres:17.7-alpine")) {
      postgres.start();
      var data =
          new DriverManagerDataSource(
              postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
      Flyway.configure().dataSource(data).load().migrate();
      var jdbc = new JdbcTemplate(data);
      persistence = new JpaPersistenceFixture(data);
      var tx = persistence.transactions;
      var receipts = new CommandReceiptStore(persistence.activations, persistence.receipts, tx);
      var service = new QuizAuthoringService(persistence.authoring, tx, receipts);
      UUID activation = UUID.randomUUID();
      Path key = temp.resolve("key");
      Files.writeString(key, Base64.getEncoder().encodeToString(new byte[32]));
      try (var credentials =
          new ActivationCredentialStore(new QuizProperties.Encryption("key", Map.of("key", key)))) {
        var activations =
            new ActivationService(
                persistence.activations, persistence.lifecycle, persistence.clock, tx, credentials);
        var state = activations.prepare(activation, "call", "1", "local", "secret", Map.of());
        activations.connected(activation, state.generation());
        var principal =
            new LaunchPrincipal(
                activation,
                "call",
                "room",
                "subject",
                "quiz",
                "participant",
                "moderator",
                List.of("quiz:read", "quiz:answer", "quiz:manage"),
                Instant.now().plusSeconds(120),
                true);
        activations.authorize(principal);
        var create =
            Map.<String, Object>of(
                "requestId",
                UUID.randomUUID().toString(),
                "format",
                "authoring-v1",
                "saveAs",
                "DRAFT",
                "definition",
                Map.of("questions", List.of()));
        var created = service.create(principal, create);
        UUID quiz = UUID.fromString((String) created.get("quizId"));
        assertEquals(created, service.create(principal, create));
        var reused = new java.util.HashMap<>(create);
        reused.put("saveAs", "READY");
        reused.put("definition", complete());
        assertEquals(
            "REQUEST_ID_REUSED",
            assertThrows(QuizFailure.class, () -> service.create(principal, reused)).getMessage());
        var update =
            Map.<String, Object>of(
                "requestId",
                UUID.randomUUID().toString(),
                "expectedControlVersion",
                0,
                "definition",
                complete());
        assertEquals("DRAFT", service.update(principal, quiz, update).get("state"));
        var definition = service.definition(principal, quiz);
        var ready =
            Map.<String, Object>of(
                "requestId", UUID.randomUUID().toString(), "expectedControlVersion", 1);
        assertEquals("READY", service.ready(principal, quiz, ready).get("state"));
        assertEquals(service.ready(principal, quiz, ready), service.ready(principal, quiz, ready));
        var exported = service.export(principal, quiz);
        assertEquals("Quiz", exported.get("title"));
        var speaker =
            new LaunchPrincipal(
                activation,
                "call",
                "room",
                "subject",
                "quiz",
                "participant",
                "speaker",
                List.of("quiz:read"),
                Instant.now().plusSeconds(120),
                true);
        assertEquals(
            403, assertThrows(QuizFailure.class, () -> service.definition(speaker, quiz)).status());
        var foreign =
            Map.<String, Object>of(
                "requestId",
                UUID.randomUUID().toString(),
                "expectedControlVersion",
                2,
                "definition",
                Map.of(
                    "title",
                    "Q",
                    "questions",
                    List.of(
                        Map.of(
                            "id",
                            UUID.randomUUID().toString(),
                            "text",
                            "Q",
                            "choiceType",
                            "SINGLE",
                            "options",
                            List.of(Map.of("text", "A"), Map.of("text", "B"))))));
        assertEquals(
            422,
            assertThrows(QuizFailure.class, () -> service.update(principal, quiz, foreign))
                .status());
        assertEquals(exported, service.export(principal, quiz));
        jdbc.update(
            "UPDATE quiz SET state='COMPLETED',completed_at=clock_timestamp() WHERE id=?", quiz);
        UUID template = UUID.randomUUID();
        jdbc.update(
            "INSERT INTO"
                + " quiz_template(id,room_id,state,title,definition_json,version,created_by,updated_by)"
                + " VALUES (?,'room','READY','Quiz',?::jsonb,7,'s','s')",
            template,
            JsonMapper.builder().build().writeValueAsString(definition.get("definition")));
        var copyRequest =
            Map.<String, Object>of(
                "requestId",
                UUID.randomUUID().toString(),
                "templateId",
                template.toString(),
                "expectedTemplateVersion",
                7,
                "saveAs",
                "READY");
        UUID copy = UUID.fromString((String) service.create(principal, copyRequest).get("quizId"));
        assertEquals(exported, service.export(principal, copy));
        jdbc.update("DELETE FROM quiz_template WHERE id=?", template);
        assertEquals(exported, service.export(principal, copy));
        assertNotEquals(
            jdbc.queryForObject("SELECT id FROM question WHERE quiz_id=?", UUID.class, quiz),
            jdbc.queryForObject("SELECT id FROM question WHERE quiz_id=?", UUID.class, copy));
        var library = new TemplateService(persistence.templates, persistence.clock, tx, receipts);
        var createTemplate =
            Map.<String, Object>of(
                "requestId",
                UUID.randomUUID().toString(),
                "format",
                "import-v1",
                "saveAs",
                "READY",
                "definition",
                exported);
        var templateAck = library.create(principal, createTemplate);
        UUID shared = UUID.fromString((String) templateAck.get("templateId"));
        assertEquals(templateAck, library.create(principal, createTemplate));
        library.create(
            principal,
            Map.of(
                "requestId",
                UUID.randomUUID().toString(),
                "format",
                "authoring-v1",
                "saveAs",
                "DRAFT",
                "definition",
                Map.of("questions", List.of())));
        var page = library.list(principal, null, 1);
        assertNotNull(page.get("nextCursor"));
        assertEquals(
            1,
            ((List<?>) library.list(principal, (String) page.get("nextCursor"), 1).get("items"))
                .size());
        UUID secondActivation = UUID.randomUUID();
        var secondState =
            activations.prepare(secondActivation, "next-call", "1", "local", "secret2", Map.of());
        activations.connected(secondActivation, secondState.generation());
        var nextCall =
            new LaunchPrincipal(
                secondActivation,
                "next-call",
                "room",
                "new-call-subject",
                "quiz",
                "participant",
                "moderator",
                principal.permissions(),
                Instant.now().plusSeconds(120),
                true);
        activations.authorize(nextCall);
        var sharedDefinition =
            new java.util.HashMap<>(
                QuizAuthoringService.object(library.get(nextCall, shared).get("definition")));
        sharedDefinition.put("title", "Shared");
        var edit =
            Map.<String, Object>of(
                "requestId",
                UUID.randomUUID().toString(),
                "expectedTemplateVersion",
                0,
                "saveAs",
                "READY",
                "definition",
                sharedDefinition);
        assertEquals(1, library.update(nextCall, shared, edit).get("version"));
        var stale = new java.util.HashMap<>(edit);
        stale.put("requestId", UUID.randomUUID().toString());
        assertEquals(
            "TEMPLATE_VERSION_CONFLICT",
            assertThrows(QuizFailure.class, () -> library.update(principal, shared, stale))
                .getMessage());
        assertEquals(
            403, assertThrows(QuizFailure.class, () -> library.get(speaker, shared)).status());
        var deletion =
            Map.<String, Object>of(
                "requestId", UUID.randomUUID().toString(), "expectedTemplateVersion", 1);
        assertEquals(true, library.delete(principal, shared, deletion).get("deleted"));
        assertEquals(true, library.delete(principal, shared, deletion).get("deleted"));
        assertEquals(exported, service.export(principal, copy));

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
                service,
                timers);
        var start =
            Map.<String, Object>of(
                "requestId",
                UUID.randomUUID().toString(),
                "quizId",
                copy.toString(),
                "type",
                "START",
                "expectedControlVersion",
                0);
        var started = commands.command(principal, start);
        assertEquals("RUNNING", started.get("state"));
        UUID current =
            jdbc.queryForObject(
                "SELECT current_question_id FROM quiz WHERE id=?", UUID.class, copy);
        UUID optionId =
            jdbc.queryForObject(
                "SELECT id FROM question_option WHERE question_id=? ORDER BY ordinal LIMIT 1",
                UUID.class,
                current);
        var answers =
            new AnswerService(
                persistence.questions,
                persistence.options,
                persistence.answers,
                persistence.selections,
                persistence.cohorts,
                persistence.quizzes,
                receipts,
                service,
                timers);
        var answerRequest =
            Map.<String, Object>of(
                "requestId",
                UUID.randomUUID().toString(),
                "quizId",
                copy.toString(),
                "questionId",
                current.toString(),
                "optionIds",
                List.of(optionId.toString()),
                "expectedAnswerRevision",
                0);
        assertEquals(1, answers.answer(principal, answerRequest).get("answerRevision"));
        assertEquals(1, answers.answer(principal, answerRequest).get("answerRevision"));
        assertEquals(
            1,
            jdbc.queryForObject(
                "SELECT count(*) FROM answer WHERE question_id=?", Integer.class, current));
        assertEquals(
            1,
            jdbc.queryForObject(
                "SELECT count(*) FROM question_participant WHERE question_id=?",
                Integer.class,
                current));
        try (var answerPool = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
          var gate = new java.util.concurrent.CountDownLatch(1);
          var work = new java.util.ArrayList<java.util.concurrent.Future<?>>();
          for (int n = 0; n < 30; n++) {
            int index = n;
            work.add(
                answerPool.submit(
                    () -> {
                      gate.await();
                      var actor =
                          new LaunchPrincipal(
                              activation,
                              "call",
                              "room",
                              "speaker-" + index,
                              "quiz",
                              "device-" + index,
                              "speaker",
                              List.of("quiz:read", "quiz:answer"),
                              Instant.now().plusSeconds(120),
                              true);
                      return answers.answer(
                          actor,
                          Map.of(
                              "requestId",
                              UUID.randomUUID().toString(),
                              "quizId",
                              copy.toString(),
                              "questionId",
                              current.toString(),
                              "optionIds",
                              List.of(optionId.toString()),
                              "expectedAnswerRevision",
                              0));
                    }));
          }
          gate.countDown();
          for (var future : work) future.get(15, java.util.concurrent.TimeUnit.SECONDS);
          assertEquals(
              31,
              jdbc.queryForObject(
                  "SELECT count(*) FROM answer WHERE question_id=?", Integer.class, current));
          assertEquals(
              31,
              jdbc.queryForObject(
                  "SELECT count(*) FROM question_participant WHERE question_id=?",
                  Integer.class,
                  current));
          var race = new java.util.concurrent.CyclicBarrier(2);
          var revisions = new java.util.ArrayList<java.util.concurrent.Future<String>>();
          for (int n = 0; n < 2; n++)
            revisions.add(
                answerPool.submit(
                    () -> {
                      race.await();
                      try {
                        answers.answer(
                            principal,
                            Map.of(
                                "requestId",
                                UUID.randomUUID().toString(),
                                "quizId",
                                copy.toString(),
                                "questionId",
                                current.toString(),
                                "optionIds",
                                List.of(optionId.toString()),
                                "expectedAnswerRevision",
                                1));
                        return "OK";
                      } catch (QuizFailure failure) {
                        return failure.getMessage();
                      }
                    }));
          var decisions =
              List.of(
                  revisions.get(0).get(5, java.util.concurrent.TimeUnit.SECONDS),
                  revisions.get(1).get(5, java.util.concurrent.TimeUnit.SECONDS));
          assertEquals(1, decisions.stream().filter("OK"::equals).count());
          assertEquals(1, decisions.stream().filter("ANSWER_REVISION_CONFLICT"::equals).count());
          assertEquals(
              2L,
              jdbc.queryForObject(
                  "SELECT revision FROM answer WHERE question_id=? AND subject_id='subject'",
                  Long.class,
                  current));
        }

        try (var pool = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
          var gate = new java.util.concurrent.CyclicBarrier(2);
          var futures = new java.util.ArrayList<java.util.concurrent.Future<String>>();
          for (int n = 0; n < 2; n++)
            futures.add(
                pool.submit(
                    () -> {
                      gate.await();
                      try {
                        commands.command(
                            principal,
                            Map.of(
                                "requestId",
                                UUID.randomUUID().toString(),
                                "quizId",
                                copy.toString(),
                                "type",
                                "CLOSE_QUESTION",
                                "questionId",
                                current.toString(),
                                "expectedControlVersion",
                                1));
                        return "OK";
                      } catch (QuizFailure failure) {
                        return failure.getMessage();
                      }
                    }));
          var outcomes =
              List.of(
                  futures.get(0).get(5, java.util.concurrent.TimeUnit.SECONDS),
                  futures.get(1).get(5, java.util.concurrent.TimeUnit.SECONDS));
          assertEquals(1, outcomes.stream().filter("OK"::equals).count());
          assertEquals(1, outcomes.stream().filter("CONTROL_VERSION_CONFLICT"::equals).count());
        }
        assertEquals(1, answers.answer(principal, answerRequest).get("answerRevision"));
        var late = new java.util.HashMap<>(answerRequest);
        late.put("requestId", UUID.randomUUID().toString());
        late.put("expectedAnswerRevision", 1);
        assertEquals(
            "QUESTION_CLOSED",
            assertThrows(QuizFailure.class, () -> answers.answer(principal, late)).getMessage());
        assertEquals(
            "COMPLETED",
            commands
                .command(
                    principal,
                    Map.of(
                        "requestId",
                        UUID.randomUUID().toString(),
                        "quizId",
                        copy.toString(),
                        "type",
                        "NEXT_QUESTION",
                        "questionId",
                        current.toString(),
                        "expectedControlVersion",
                        2))
                .get("state"));
        assertEquals(started, commands.command(principal, start));

        var restrictedDefinition = new java.util.HashMap<>(complete());
        Object questionDefinition = ((List<?>) restrictedDefinition.get("questions")).getFirst();
        restrictedDefinition.put(
            "questions", List.of(questionDefinition, questionDefinition, questionDefinition));
        restrictedDefinition.put(
            "rules", Map.of("timerMode", "MANUAL", "allowChange", false, "revealPolicy", "NEVER"));
        UUID restricted =
            UUID.fromString(
                (String)
                    service
                        .create(
                            principal,
                            Map.of(
                                "requestId",
                                UUID.randomUUID().toString(),
                                "format",
                                "authoring-v1",
                                "saveAs",
                                "READY",
                                "definition",
                                restrictedDefinition))
                        .get("quizId"));
        commands.command(
            principal,
            Map.of(
                "requestId",
                UUID.randomUUID().toString(),
                "quizId",
                restricted.toString(),
                "type",
                "START",
                "expectedControlVersion",
                0));
        UUID restrictedQuestion =
            jdbc.queryForObject(
                "SELECT current_question_id FROM quiz WHERE id=?", UUID.class, restricted);
        UUID restrictedOption =
            jdbc.queryForObject(
                "SELECT id FROM question_option WHERE question_id=? ORDER BY ordinal LIMIT 1",
                UUID.class,
                restrictedQuestion);
        var lockedAnswer =
            Map.<String, Object>of(
                "requestId",
                UUID.randomUUID().toString(),
                "quizId",
                restricted.toString(),
                "questionId",
                restrictedQuestion.toString(),
                "optionIds",
                List.of(restrictedOption.toString()),
                "expectedAnswerRevision",
                0);
        answers.answer(principal, lockedAnswer);
        var replacement = new java.util.HashMap<>(lockedAnswer);
        replacement.put("requestId", UUID.randomUUID().toString());
        replacement.put("expectedAnswerRevision", 1);
        assertEquals(
            "ANSWER_LOCKED",
            assertThrows(QuizFailure.class, () -> answers.answer(principal, replacement))
                .getMessage());
        commands.command(
            principal,
            Map.of(
                "requestId",
                UUID.randomUUID().toString(),
                "quizId",
                restricted.toString(),
                "type",
                "FINISH",
                "expectedControlVersion",
                1));
        assertEquals(
            2,
            jdbc.queryForObject(
                "SELECT count(*) FROM question WHERE quiz_id=? AND state='NOT_OPENED'",
                Integer.class,
                restricted));
        assertEquals(
            "QUIZ_FINISHED",
            jdbc.queryForObject(
                "SELECT close_reason FROM question WHERE id=?", String.class, restrictedQuestion));

        for (int attempt = 0; attempt < 10; attempt++) {
          UUID racing =
              UUID.fromString(
                  (String)
                      service
                          .create(
                              principal,
                              Map.of(
                                  "requestId",
                                  UUID.randomUUID().toString(),
                                  "format",
                                  "authoring-v1",
                                  "saveAs",
                                  "READY",
                                  "definition",
                                  complete()))
                          .get("quizId"));
          commands.command(
              principal,
              Map.of(
                  "requestId",
                  UUID.randomUUID().toString(),
                  "quizId",
                  racing.toString(),
                  "type",
                  "START",
                  "expectedControlVersion",
                  0));
          UUID rq =
              jdbc.queryForObject(
                  "SELECT current_question_id FROM quiz WHERE id=?", UUID.class, racing);
          UUID ro =
              jdbc.queryForObject(
                  "SELECT id FROM question_option WHERE question_id=? ORDER BY ordinal LIMIT 1",
                  UUID.class,
                  rq);
          var raceAnswer =
              Map.<String, Object>of(
                  "requestId",
                  UUID.randomUUID().toString(),
                  "quizId",
                  racing.toString(),
                  "questionId",
                  rq.toString(),
                  "optionIds",
                  List.of(ro.toString()),
                  "expectedAnswerRevision",
                  0);
          try (var pool = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var gate = new java.util.concurrent.CyclicBarrier(2);
            var submitted =
                pool.submit(
                    () -> {
                      gate.await();
                      try {
                        answers.answer(principal, raceAnswer);
                        return "OK";
                      } catch (QuizFailure failure) {
                        return failure.getMessage();
                      }
                    });
            var closed =
                pool.submit(
                    () -> {
                      gate.await();
                      return commands.command(
                          principal,
                          Map.of(
                              "requestId",
                              UUID.randomUUID().toString(),
                              "quizId",
                              racing.toString(),
                              "type",
                              "CLOSE_QUESTION",
                              "expectedControlVersion",
                              1));
                    });
            String decision = submitted.get(5, java.util.concurrent.TimeUnit.SECONDS);
            closed.get(5, java.util.concurrent.TimeUnit.SECONDS);
            assertTrue(List.of("OK", "QUESTION_CLOSED").contains(decision));
            assertEquals(
                "OK".equals(decision) ? 1 : 0,
                jdbc.queryForObject(
                    "SELECT count(*) FROM answer WHERE question_id=?", Integer.class, rq));
            assertEquals(
                "OK".equals(decision) ? 3L : 2L,
                jdbc.queryForObject(
                    "SELECT state_version FROM quiz WHERE id=?", Long.class, racing));
            if ("OK".equals(decision))
              assertEquals(1, answers.answer(principal, raceAnswer).get("answerRevision"));
            else
              assertEquals(
                  decision,
                  assertThrows(QuizFailure.class, () -> answers.answer(principal, raceAnswer))
                      .getMessage());
          }
          commands.command(
              principal,
              Map.of(
                  "requestId",
                  UUID.randomUUID().toString(),
                  "quizId",
                  racing.toString(),
                  "type",
                  "FINISH",
                  "expectedControlVersion",
                  2));
        }
        // Retry from a newly constructed service on the same DB returns the original receipt.
        var restarted =
            new QuizAuthoringService(
                persistence.authoring,
                tx,
                new CommandReceiptStore(persistence.activations, persistence.receipts, tx));
        assertEquals(created, restarted.create(principal, create));
      }
    }
  }

  private static Map<String, Object> complete() {
    return Map.of(
        "title",
        "Quiz",
        "questions",
        List.of(
            Map.of(
                "text",
                "Question",
                "choiceType",
                "SINGLE",
                "options",
                List.of(Map.of("text", "A", "correct", true), Map.of("text", "B")))));
  }
}
