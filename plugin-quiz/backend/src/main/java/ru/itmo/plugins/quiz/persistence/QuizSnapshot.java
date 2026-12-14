package ru.itmo.plugins.quiz.persistence;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public record QuizSnapshot(
    UUID id,
    UUID activationId,
    String title,
    String state,
    UUID currentQuestionId,
    String timerMode,
    Integer seconds,
    Boolean allowChange,
    String reveal,
    Instant quizDeadline,
    long controlVersion,
    long stateVersion,
    String endReason) {
  public Map<String, Object> row() {
    var result = new HashMap<String, Object>();
    result.put("id", id);
    result.put("activation_id", activationId);
    result.put("title", title);
    result.put("state", state);
    result.put("current_question_id", currentQuestionId);
    result.put("timer_mode", timerMode);
    result.put("seconds", seconds);
    result.put("allow_change", allowChange);
    result.put("reveal", reveal);
    result.put("quiz_deadline", quizDeadline);
    result.put("control_version", controlVersion);
    result.put("state_version", stateVersion);
    result.put("end_reason", endReason);
    return result;
  }
}
