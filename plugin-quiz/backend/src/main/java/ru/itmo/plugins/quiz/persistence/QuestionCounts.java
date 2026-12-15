package ru.itmo.plugins.quiz.persistence;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public interface QuestionCounts {
  UUID getId();

  long getExpectedCount();

  long getAnsweredCount();

  long getGradedCount();

  long getCorrectCount();

  long getPartialCount();

  long getIncorrectCount();

  long getUngradedCount();

  default Map<String, Object> row() {
    var row = new HashMap<String, Object>();
    row.put("id", getId());
    row.put("expected_count", getExpectedCount());
    row.put("answered_count", getAnsweredCount());
    row.put("graded_count", getGradedCount());
    row.put("correct_count", getCorrectCount());
    row.put("partial_count", getPartialCount());
    row.put("incorrect_count", getIncorrectCount());
    row.put("ungraded_count", getUngradedCount());
    return row;
  }
}
