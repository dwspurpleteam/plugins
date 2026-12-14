package ru.itmo.plugins.quiz;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import org.flywaydb.core.Flyway;
import org.hibernate.SessionFactory;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import ru.itmo.plugins.quiz.application.AnswerService;
import ru.itmo.plugins.quiz.application.CommandReceiptStore;
import ru.itmo.plugins.quiz.application.QuizAuthoringService;
import ru.itmo.plugins.quiz.application.QuizQueryService;
import ru.itmo.plugins.quiz.application.QuizTimers;
import ru.itmo.plugins.quiz.application.QuizViews;
import ru.itmo.plugins.quiz.domain.QuizDefinition;
import ru.itmo.plugins.quiz.domain.QuizDefinition.ChoiceType;
import ru.itmo.plugins.quiz.domain.QuizDefinition.Option;
import ru.itmo.plugins.quiz.domain.QuizDefinition.Question;
import ru.itmo.plugins.quiz.domain.QuizDefinition.RevealPolicy;
import ru.itmo.plugins.quiz.domain.QuizDefinition.Rules;
import ru.itmo.plugins.quiz.domain.QuizDefinition.TimerMode;
import ru.itmo.plugins.quiz.persistence.MemberEntity;
import ru.itmo.plugins.quiz.platform.LaunchPrincipal;

@Tag("postgres")
class JpaRuntimePostgresTest {
  @Test
  void runtimeProjectionsStayBoundedAndSameTimeReplacementAdvancesRevision() {
    try (var postgres = new PostgreSQLContainer("postgres:17.7-alpine")) {
      postgres.start();
      var source =
          new DriverManagerDataSource(
              postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
      Flyway.configure().dataSource(source).load().migrate();
      try (var p = new JpaPersistenceFixture(source)) {
        var jdbc = new JdbcTemplate(source);
        UUID activation = UUID.randomUUID(), quiz = UUID.randomUUID();
        jdbc.update(
            """
            insert into activation(id,plugin_id,call_id,room_id,status,sdk_status,plugin_version,registry_id,
              immutable_control_hash,secret_fingerprint,activation_secret_ciphertext,secret_nonce,secret_key_id)
            values (?,'quiz','call','room','ACTIVE','CONNECTED','1','test',?,?,?,?,'key')
            """,
            activation,
            new byte[32],
            new byte[32],
            new byte[32],
            new byte[12]);
        var now = p.clock.now();
        var definition =
            new QuizDefinition(
                "Queries",
                IntStream.range(0, 20)
                    .mapToObj(
                        index ->
                            new Question(
                                UUID.randomUUID(),
                                "Q" + index,
                                ChoiceType.SINGLE,
                                List.of(
                                    new Option(UUID.randomUUID(), "Yes", true),
                                    new Option(UUID.randomUUID(), "No", false))))
                    .toList(),
                new Rules(TimerMode.GLOBAL, 120, true, RevealPolicy.AFTER_QUIZ));
        UUID question = definition.questions().getFirst().id();
        UUID option = definition.questions().getFirst().options().getFirst().id();
        p.transactions.executeWithoutResult(
            status -> {
              p.authoring.create(quiz, activation, "READY", null, null);
              p.authoring.replace(quiz, definition);
              var members =
                  IntStream.range(0, 30)
                      .mapToObj(
                          index -> {
                            var member = new MemberEntity();
                            member.activationId = activation;
                            member.subjectId = "s" + index;
                            member.participantIdentity = "device" + index;
                            member.memberRole = "speaker";
                            member.present = true;
                            member.observedAt = now;
                            return member;
                          })
                      .toList();
              p.members.saveAllAndFlush(members);
              p.activations.roster(activation, "room", 1, now);
              p.quizzes.start(quiz, now, now.plusSeconds(120));
              p.questions.open(question, quiz, activation, now, null, false);
              p.quizzes.current(quiz, question);
              p.cohorts.open(question, activation, now);
            });
        p.transactions.executeWithoutResult(
            status -> {
              p.activations.lockBinding(activation).orElseThrow();
              p.quizzes.lockSnapshot(quiz, activation).orElseThrow();
              p.questions.lockSnapshot(question, quiz).orElseThrow();
              for (var entry :
                  Map.of("activation", activation, "quiz", quiz, "question", question).entrySet()) {
                var locked =
                    assertThrows(
                        java.sql.SQLException.class,
                        () -> {
                          try (var connection = source.getConnection();
                              var statement =
                                  connection.prepareStatement(
                                      "select id from "
                                          + entry.getKey()
                                          + " where id=? for update nowait")) {
                            statement.setObject(1, entry.getValue());
                            statement.executeQuery();
                          }
                        });
                assertEquals("55P03", locked.getSQLState());
              }
            });
        var receipts = new CommandReceiptStore(p.activations, p.receipts, p.transactions);
        var author = new QuizAuthoringService(p.authoring, p.transactions, receipts);
        var timers =
            new QuizTimers(
                p.activations,
                p.quizzes,
                p.questions,
                p.cohorts,
                p.audit,
                p.transactions,
                () -> now,
                ignored -> {},
                () -> true);
        var answers =
            new AnswerService(
                p.questions,
                p.options,
                p.answers,
                p.selections,
                p.cohorts,
                p.quizzes,
                receipts,
                author,
                timers);
        var principal =
            new LaunchPrincipal(
                activation,
                "call",
                "room",
                "s0",
                "quiz",
                "device0",
                "moderator",
                List.of("quiz:read", "quiz:manage", "quiz:answer"),
                now.plusSeconds(120),
                true);
        var first =
            Map.<String, Object>of(
                "requestId",
                UUID.randomUUID().toString(),
                "quizId",
                quiz.toString(),
                "questionId",
                question.toString(),
                "optionIds",
                List.of(option.toString()),
                "expectedAnswerRevision",
                0);
        var statistics =
            p.entities.getEntityManagerFactory().unwrap(SessionFactory.class).getStatistics();
        statistics.setStatisticsEnabled(true);
        statistics.clear();
        var ack = answers.answer(principal, first);
        assertEquals(11, statistics.getPrepareStatementCount());
        var replacement = new java.util.HashMap<>(first);
        replacement.put("requestId", UUID.randomUUID().toString());
        replacement.put("expectedAnswerRevision", 1);
        statistics.clear();
        var replaced = answers.answer(principal, replacement);
        assertEquals(12, statistics.getPrepareStatementCount());
        assertEquals(0, statistics.getEntityLoadCount());
        assertEquals(2, ((Number) replaced.get("answerRevision")).intValue());
        assertEquals(ack.get("acceptedAt"), replaced.get("acceptedAt"));
        statistics.clear();
        assertEquals(replaced, answers.answer(principal, replacement));
        assertEquals(2, statistics.getPrepareStatementCount());
        assertEquals(0, statistics.getEntityLoadCount());
        p.transactions.executeWithoutResult(
            status -> {
              p.answers.lock(question, principal.subjectId()).orElseThrow();
              var locked =
                  assertThrows(
                      java.sql.SQLException.class,
                      () -> {
                        try (var connection = source.getConnection();
                            var statement =
                                connection.prepareStatement(
                                    "select revision from answer where question_id=? and"
                                        + " subject_id=? for update nowait")) {
                          statement.setObject(1, question);
                          statement.setString(2, principal.subjectId());
                          statement.executeQuery();
                        }
                      });
              assertEquals("55P03", locked.getSQLState());
            });
        var version = p.streams.version(activation, "call", "room", "s0").orElseThrow();
        assertEquals(2, version.getRevision());
        var counts =
            p.statistics.counts(quiz).stream()
                .filter(c -> c.getId().equals(question))
                .findFirst()
                .orElseThrow();
        assertEquals(30, counts.getExpectedCount());
        assertEquals(1, counts.getAnsweredCount());
        assertEquals(1, counts.getCorrectCount());
        assertEquals(1, p.observation.metrics().getActive());
        assertEquals(0, p.observation.metrics().getDegraded());
        assertTrue(p.observation.lockWaiters() >= 0);
        var queries =
            new QuizQueryService(
                p.activations,
                p.quizzes,
                p.questions,
                p.options,
                p.answers,
                p.selections,
                p.statistics,
                p.transactions,
                timers);
        statistics.clear();
        assertInstanceOf(QuizViews.ModeratorSnapshot.class, queries.state(principal, quiz));
        assertEquals(11, statistics.getPrepareStatementCount());
        assertEquals(0, statistics.getEntityLoadCount());
        statistics.clear();
        assertEquals(
            30,
            p.members
                .existing(activation, IntStream.range(0, 30).mapToObj(i -> "s" + i).toList())
                .size());
        assertEquals(1, statistics.getPrepareStatementCount());
        p.transactions.executeWithoutResult(status -> p.quizzes.start(quiz, now, now));
        var due = p.deadlines.due(now, PageRequest.of(0, 32));
        assertEquals(1, due.size());
        assertEquals(activation, due.getFirst().getActivationId());
        assertEquals(now, due.getFirst().getDue());
      }
    }
  }
}
