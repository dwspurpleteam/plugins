package ru.itmo.plugins.quiz.persistence;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public record OptionSnapshot(UUID id, UUID questionId, String text, boolean isCorrect) {
  public Map<String, Object> row() {
    var result = new HashMap<String, Object>();
    result.put("id", id);
    result.put("question_id", questionId);
    result.put("text", text);
    result.put("is_correct", isCorrect);
    return result;
  }
}
