package ru.itmo.plugins.quiz.application;

import java.time.Instant;

/** Production clock is sampled from PostgreSQL after locks; tests supply a controlled source. */
@FunctionalInterface
public interface QuizTime {
  Instant now();

  static QuizTime postgres(ru.itmo.plugins.quiz.persistence.PostgresClock clock) {
    return clock::now;
  }
}
