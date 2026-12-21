package ru.itmo.plugins.quiz.domain;

import static org.junit.jupiter.api.Assertions.*;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Tag("postgres")
class DomainSchemaPostgresTest {
  @Test
  void upgradesPopulatedV4WithoutChangingAnswersOrCredentials() {
    try (var postgres = new PostgreSQLContainer("postgres:17.7-alpine")) {
      postgres.start();
      var source =
          new DriverManagerDataSource(
              postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
      Flyway.configure().dataSource(source).target("4").load().migrate();
      var jdbc = new JdbcTemplate(source);
      UUID activation = UUID.randomUUID(),
          quiz = UUID.randomUUID(),
          question = UUID.randomUUID(),
          option = UUID.randomUUID();
      byte[] encrypted = new byte[] {1, 2, 3};
      jdbc.update(
          """
                INSERT INTO activation(id,plugin_id,call_id,room_id,status,sdk_status,plugin_version,registry_id,
                immutable_control_hash,secret_fingerprint,activation_secret_ciphertext,secret_nonce,secret_key_id)
                VALUES (?,'quiz','call','room','ACTIVE','CONNECTED','1','test',?,?,?,?,'old-key')
                """,
          activation,
          new byte[32],
          new byte[32],
          encrypted,
          new byte[12]);
      jdbc.update(
          "INSERT INTO quiz(id,activation_id,state,started_at) VALUES (?,?,'RUNNING',clock_timestamp())",
          quiz,
          activation);
      jdbc.update(
          "INSERT INTO question(id,quiz_id,ordinal,state,opened_at) VALUES (?,?,0,'OPEN',clock_timestamp())",
          question,
          quiz);
      jdbc.update("UPDATE quiz SET current_question_id=? WHERE id=?", question, quiz);
      jdbc.update(
          "INSERT INTO question_option(id,question_id,ordinal) VALUES (?,?,0)", option, question);
      jdbc.update(
          "INSERT INTO question_participant(question_id,subject_id) VALUES (?,'subject')",
          question);
      jdbc.update(
          "INSERT INTO answer(question_id,subject_id,revision,accepted_at) VALUES (?,'subject',7,clock_timestamp())",
          question);
      jdbc.update(
          "INSERT INTO answer_selection(question_id,subject_id,option_id) VALUES (?,'subject',?)",
          question,
          option);
      Flyway.configure().dataSource(source).load().migrate();
      assertEquals(
          7,
          jdbc.queryForObject(
              "SELECT revision FROM answer WHERE question_id=?", Integer.class, question));
      assertEquals(
          option,
          jdbc.queryForObject(
              "SELECT option_id FROM answer_selection WHERE question_id=?", UUID.class, question));
      assertArrayEquals(
          encrypted,
          jdbc.queryForObject(
              "SELECT activation_secret_ciphertext FROM activation WHERE id=?",
              byte[].class,
              activation));
      assertEquals(
          "old-key",
          jdbc.queryForObject(
              "SELECT secret_key_id FROM activation WHERE id=?", String.class, activation));
      assertEquals(
          0,
          jdbc.queryForObject(
              "SELECT sdk_retry_count FROM activation WHERE id=?", Integer.class, activation));
      assertNull(
          jdbc.queryForObject(
              "SELECT lifecycle_checked_at FROM activation WHERE id=?",
              java.sql.Timestamp.class,
              activation));
      Flyway.configure().dataSource(source).load().validate();
    }
  }

  @Test
  void ownershipUniquenessAndLibraryRetentionAreDatabaseEnforced() {
    try (var postgres = new PostgreSQLContainer("postgres:17.7-alpine")) {
      postgres.start();
      var source =
          new DriverManagerDataSource(
              postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
      Flyway.configure().dataSource(source).load().migrate();
      var jdbc = new JdbcTemplate(source);
      UUID activation = UUID.randomUUID(),
          template = UUID.randomUUID(),
          quiz = UUID.randomUUID(),
          question = UUID.randomUUID(),
          other = UUID.randomUUID(),
          option = UUID.randomUUID();
      jdbc.update(
          "INSERT INTO activation(id,plugin_id,call_id,secret_fingerprint,status,sdk_status,stopped_at) VALUES (?,'quiz','call',?,'STOPPED','STOPPED',clock_timestamp())",
          activation,
          new byte[32]);
      jdbc.update(
          "INSERT INTO quiz_template(id,room_id,state,definition_json,created_by,updated_by) VALUES (?,'room','DRAFT','{}','subject','subject')",
          template);
      jdbc.update(
          "INSERT INTO quiz(id,activation_id,source_template_id,state) VALUES (?,?,?,'DRAFT')",
          quiz,
          activation,
          template);
      assertThrows(
          org.springframework.dao.DuplicateKeyException.class,
          () ->
              jdbc.update(
                  "INSERT INTO quiz(id,activation_id,state) VALUES (?,?,'DRAFT')",
                  UUID.randomUUID(),
                  activation));
      jdbc.update(
          "INSERT INTO question(id,quiz_id,ordinal,state,opened_at) VALUES (?,?,0,'OPEN',clock_timestamp())",
          question,
          quiz);
      assertThrows(
          org.springframework.dao.DuplicateKeyException.class,
          () ->
              jdbc.update(
                  "INSERT INTO question(id,quiz_id,ordinal,state,opened_at) VALUES (?,?,1,'OPEN',clock_timestamp())",
                  UUID.randomUUID(),
                  quiz));
      jdbc.update("INSERT INTO question(id,quiz_id,ordinal) VALUES (?,?,1)", other, quiz);
      jdbc.update(
          "INSERT INTO question_option(id,question_id,ordinal) VALUES (?,?,0)", option, other);
      jdbc.update(
          "INSERT INTO question_participant(question_id,subject_id) VALUES (?,'subject')",
          question);
      jdbc.update(
          "INSERT INTO answer(question_id,subject_id,revision,accepted_at) VALUES (?,'subject',1,clock_timestamp())",
          question);
      assertThrows(
          org.springframework.dao.DataIntegrityViolationException.class,
          () ->
              jdbc.update(
                  "INSERT INTO answer_selection(question_id,subject_id,option_id) VALUES (?,'subject',?)",
                  question,
                  option));
      jdbc.update("DELETE FROM quiz_template WHERE id=?", template);
      assertNull(
          jdbc.queryForObject("SELECT source_template_id FROM quiz WHERE id=?", UUID.class, quiz));
      UUID retained = UUID.randomUUID();
      jdbc.update(
          "INSERT INTO quiz_template(id,room_id,state,definition_json,created_by,updated_by) VALUES (?,'room','DRAFT','{}','s','s')",
          retained);
      jdbc.update("DELETE FROM activation WHERE id=?", activation);
      assertEquals(
          1,
          jdbc.queryForObject(
              "SELECT count(*) FROM quiz_template WHERE id=?", Integer.class, retained));
      assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM answer", Integer.class));
      Flyway.configure().dataSource(source).load().validate();
    }
  }
}
