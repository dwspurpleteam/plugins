package ru.itmo.plugins.quiz.application;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Set;

public final class Grading {
  private Grading() {}

  public static String grade(Set<?> key, Set<?> answer) {
    if (key.isEmpty()) return "UNGRADED";
    if (answer.isEmpty()) return "UNANSWERED";
    if (key.equals(answer)) return "CORRECT";
    return answer.stream().anyMatch(key::contains) ? "PARTIAL" : "INCORRECT";
  }

  public static Integer percentage(long correct, long denominator) {
    return denominator == 0
        ? null
        : BigDecimal.valueOf(correct)
            .multiply(BigDecimal.valueOf(100))
            .divide(BigDecimal.valueOf(denominator), 0, RoundingMode.HALF_UP)
            .intValueExact();
  }
}
