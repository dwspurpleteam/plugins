package ru.itmo.plugins.quiz.application;

import java.util.Map;
import java.util.UUID;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import ru.itmo.plugins.quiz.persistence.AuditBinding;
import ru.itmo.plugins.quiz.platform.LaunchPrincipal;

/**
 * Fixed metadata only: no bodies, selections, subjects, grants, secret fingerprints or exceptions.
 */
public final class QuizAudit {
  private static final org.slf4j.Logger LOG = LoggerFactory.getLogger(QuizAudit.class);

  private QuizAudit() {}

  public static void outcome(
      LaunchPrincipal principal,
      UUID request,
      String kind,
      Map<String, Object> payload,
      String outcome) {
    String operation = kind.split(":", 2)[0];
    if ("COMMAND".equals(operation)
        && payload.get("type") instanceof String type
        && java.util.Set.of("START", "CLOSE_QUESTION", "NEXT_QUESTION", "FINISH").contains(type))
      operation = type;
    UUID quiz =
        kind.startsWith("ANSWER:") || kind.startsWith("COMMAND:")
            ? uuid(kind.substring(kind.indexOf(':') + 1))
            : null;
    emit(
        "COMMAND_" + operation,
        principal.activationId(),
        principal.callId(),
        quiz,
        uuid(payload.get("questionId")),
        outcome,
        request);
  }

  public static void afterCommit(AuditBinding row, UUID question, String event, String reason) {
    if (!TransactionSynchronizationManager.isSynchronizationActive())
      throw new IllegalStateException("Audit requires a transaction");
    TransactionSynchronizationManager.registerSynchronization(
        new TransactionSynchronization() {
          @Override
          public void afterCommit() {
            emit(event, row.activationId(), row.callId(), row.quizId(), question, reason, null);
          }
        });
  }

  private static UUID uuid(Object value) {
    try {
      return value == null ? null : UUID.fromString(value.toString());
    } catch (IllegalArgumentException invalid) {
      return null;
    }
  }

  private static String safe(String value) {
    return value != null && value.matches("[A-Za-z0-9_:.-]{1,256}") ? value : "unavailable";
  }

  private static void emit(
      String event,
      UUID activation,
      String call,
      UUID quiz,
      UUID question,
      String outcome,
      UUID request) {
    LOG.info(
        "quiz_event event={} activation={} call={} quiz={} question={} outcome={} request={}",
        safe(event),
        activation,
        safe(call),
        quiz,
        question,
        safe(outcome),
        request);
  }
}
