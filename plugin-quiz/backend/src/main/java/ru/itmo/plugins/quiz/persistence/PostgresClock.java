package ru.itmo.plugins.quiz.persistence;

import java.time.Instant;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/** Wall clock, including time spent waiting for locks; transaction_timestamp is unsuitable. */
public interface PostgresClock extends Repository<QuizTemplateEntity, java.util.UUID> {
  @Query(value = "select clock_timestamp()", nativeQuery = true)
  Instant now();
}
