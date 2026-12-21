package ru.itmo.plugins.quiz.persistence;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public record QuestionSnapshot(
    UUID id,
    UUID quizId,
    int ordinal,
    String text,
    String choiceType,
    String state,
    Instant openedAt,
    Instant closedAt,
    Instant deadline,
    String closeReason,
    String cohortBasis,
    Instant cohortObservedAt) {
  public Map<String, Object> row() {
    var result = new HashMap<String, Object>();
    result.put("id", id);
    result.put("quiz_id", quizId);
    result.put("ordinal", ordinal);
    result.put("text", text);
    result.put("choice_type", choiceType);
    result.put("state", state);
    result.put("opened_at", openedAt);
    result.put("closed_at", closedAt);
    result.put("deadline", deadline);
    result.put("close_reason", closeReason);
    result.put("cohort_basis", cohortBasis);
    result.put("cohort_observed_at", cohortObservedAt);
    return result;
  }
}
