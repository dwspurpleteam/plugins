package ru.itmo.plugins.quiz.application;

import java.time.Instant;
import org.springframework.jdbc.core.JdbcTemplate;

/** Production clock is sampled from PostgreSQL after locks; tests supply a controlled source. */
@FunctionalInterface
public interface QuizTime {
  Instant now();

  static QuizTime postgres(JdbcTemplate jdbc) {
    return () ->
        jdbc.queryForObject("SELECT clock_timestamp()", java.sql.Timestamp.class).toInstant();
  }
}
