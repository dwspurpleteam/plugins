package ru.itmo.plugins.quiz;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.flywaydb.core.Flyway;
import org.hibernate.SessionFactory;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import ru.itmo.plugins.quiz.domain.QuizDefinition;
import ru.itmo.plugins.quiz.domain.QuizDefinition.ChoiceType;
import ru.itmo.plugins.quiz.domain.QuizDefinition.Option;
import ru.itmo.plugins.quiz.domain.QuizDefinition.Question;
import ru.itmo.plugins.quiz.domain.QuizDefinition.RevealPolicy;
import ru.itmo.plugins.quiz.domain.QuizDefinition.Rules;
import ru.itmo.plugins.quiz.domain.QuizDefinition.TimerMode;

@Tag("postgres")
class JpaAuthoringPostgresTest {
  @Test
  void definitionUsesTwoProjectionsRegardlessOfQuestionAndOptionCount() {
    try (var postgres = new PostgreSQLContainer("postgres:17.7-alpine")) {
      postgres.start();
      var source =
          new DriverManagerDataSource(
              postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
      Flyway.configure().dataSource(source).load().migrate();
      try (var persistence = new JpaPersistenceFixture(source)) {
        var jdbc = new JdbcTemplate(source);
        UUID activation = UUID.randomUUID();
        jdbc.update(
            """
            insert into activation(id,plugin_id,call_id,secret_fingerprint,status,sdk_status,stopped_at)
            values (?,'quiz','call',?,'STOPPED','STOPPED',clock_timestamp())
            """,
            activation,
            new byte[32]);
        UUID quiz = UUID.randomUUID();
        var definition =
            new QuizDefinition(
                "Projection test",
                IntStream.range(0, 20)
                    .mapToObj(
                        index ->
                            new Question(
                                UUID.randomUUID(),
                                "Question " + index,
                                ChoiceType.SINGLE,
                                List.of(
                                    new Option(UUID.randomUUID(), "Yes", true),
                                    new Option(UUID.randomUUID(), "No", false))))
                    .toList(),
                new Rules(TimerMode.MANUAL, null, true, RevealPolicy.AFTER_QUIZ));
        persistence.transactions.executeWithoutResult(
            status -> {
              persistence.authoring.create(quiz, activation, "READY", null, null);
              persistence.authoring.replace(quiz, definition);
            });
        var row =
            persistence.transactions.execute(
                status -> persistence.authoring.quiz(quiz, activation, false));
        var statistics =
            persistence
                .entities
                .getEntityManagerFactory()
                .unwrap(SessionFactory.class)
                .getStatistics();
        statistics.setStatisticsEnabled(true);
        statistics.clear();
        var loaded =
            persistence.transactions.execute(status -> persistence.authoring.definition(row));
        assertEquals(definition, loaded);
        assertEquals(2, statistics.getPrepareStatementCount());
        assertEquals(0, statistics.getEntityLoadCount());
      }
    }
  }
}
