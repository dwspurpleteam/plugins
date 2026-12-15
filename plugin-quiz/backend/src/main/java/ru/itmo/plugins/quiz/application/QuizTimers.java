package ru.itmo.plugins.quiz.application;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.function.*;
import org.springframework.transaction.support.TransactionTemplate;
import ru.itmo.plugins.quiz.persistence.ActivationRepository;
import ru.itmo.plugins.quiz.persistence.AuditRepository;
import ru.itmo.plugins.quiz.persistence.CohortRepository;
import ru.itmo.plugins.quiz.persistence.QuestionRepository;
import ru.itmo.plugins.quiz.persistence.QuizRepository;
import ru.itmo.plugins.quiz.platform.LaunchPrincipal;
import ru.itmo.plugins.quiz.realtime.MutationNotice;

/** One deadline algorithm for worker, request guards, reads and roster reconciliation. */
public final class QuizTimers {
  public record Decision(Map<String, Object> quiz, Instant time, Map<String, Object> question) {}

  private final ActivationRepository activations;
  private final QuizRepository quizzes;
  private final QuestionRepository questions;
  private final CohortRepository cohorts;
  private final AuditRepository audit;
  private final TransactionTemplate transactions;
  private final QuizTime time;
  private final Consumer<MutationNotice> notifications;
  private final BooleanSupplier fence;

  public QuizTimers(
      ActivationRepository activations,
      QuizRepository quizzes,
      QuestionRepository questions,
      CohortRepository cohorts,
      AuditRepository audit,
      TransactionTemplate transactions,
      QuizTime time,
      Consumer<MutationNotice> notifications,
      BooleanSupplier fence) {
    this.activations = activations;
    this.quizzes = quizzes;
    this.questions = questions;
    this.cohorts = cohorts;
    this.audit = audit;
    this.transactions = transactions;
    this.time = time;
    this.notifications = notifications;
    this.fence = fence;
  }

  public Instant now() {
    return time.now();
  }

  public void catchUp(LaunchPrincipal principal) {
    transactions.executeWithoutResult(
        status -> {
          var activation = activations.lockBinding(principal.activationId()).orElse(null);
          if (activation == null
              || !"ACTIVE".equals(activation.status())
              || !principal.callId().equals(activation.callId())
              || !principal.roomId().equals(activation.roomId()))
            throw new QuizFailure(404, "ACTIVATION_BINDING_MISMATCH");
          if (!principal.expiresAt().isAfter(Instant.now()))
            throw new QuizFailure(401, "GRANT_EXPIRED");
          catchUpWithinActivation(principal.activationId());
        });
  }

  public void catchUpActivation(UUID activation) {
    transactions.executeWithoutResult(
        status -> {
          var locked = activations.lockBinding(activation).orElse(null);
          if (locked != null && "ACTIVE".equals(locked.status()))
            catchUpWithinActivation(activation);
        });
  }

  /** Caller holds activation lock. Never apply fresh roster before this historical progression. */
  public void catchUpWithinActivation(UUID activation) {
    for (var quiz : quizzes.lockRunningSnapshots(activation))
      advanceQuizLocked(activation, quiz.id(), quiz.row());
  }

  public Decision advanceLocked(UUID activation, UUID quiz) {
    if (!fence.getAsBoolean()) throw new QuizFailure(503, "RUNTIME_UNAVAILABLE");
    var row = quizzes.lockSnapshot(quiz, activation).orElseThrow().row();
    return advanceQuizLocked(activation, quiz, row);
  }

  /** Caller has already locked this quiz after the activation and verified its binding. */
  public Decision advanceQuizLocked(UUID activation, UUID quiz, Map<String, Object> row) {
    if (!fence.getAsBoolean()) throw new QuizFailure(503, "RUNTIME_UNAVAILABLE");
    Map<String, Object> current = question(row); // Lock question before sampling decisionTime.
    Instant decision = time.now();
    int transitions = 0;
    if ("RUNNING".equals(row.get("state"))) {
      if ("GLOBAL".equals(row.get("timer_mode")) && due(row.get("quiz_deadline"), decision)) {
        Instant deadline = instant(row.get("quiz_deadline"));
        if (current != null && "OPEN".equals(current.get("state")))
          close((UUID) current.get("id"), deadline, "DEADLINE");
        finish(quiz, deadline, "TIME_EXPIRED");
        bump(quiz);
        transitions++;
      } else if ("QUESTION".equals(row.get("timer_mode"))) {
        while (current != null
            && "OPEN".equals(current.get("state"))
            && due(current.get("deadline"), decision)) {
          if (!fence.getAsBoolean()) throw new QuizFailure(503, "RUNTIME_UNAVAILABLE");
          Instant deadline = instant(current.get("deadline"));
          close((UUID) current.get("id"), deadline, "DEADLINE");
          var next =
              questions.lockNext(
                  quiz,
                  ((Number) current.get("ordinal")).intValue(),
                  org.springframework.data.domain.PageRequest.of(0, 1));
          if (next.isEmpty()) {
            finish(quiz, deadline, "TIME_EXPIRED");
            bump(quiz);
            transitions++;
            break;
          }
          open(
              activation,
              quiz,
              next.getFirst().id,
              deadline,
              (String) row.get("timer_mode"),
              ((Number) row.get("seconds")).intValue(),
              true);
          bump(quiz);
          transitions++;
          current = questions.lockSnapshot(next.getFirst().id, quiz).orElseThrow().row();
          if (transitions > 1000) throw new QuizFailure(503, "INVALID_TIMER_STATE");
        }
      }
    }
    if (transitions > 0)
      MutationNotice.afterCommit(notifications, new MutationNotice(activation, null, false, false));
    // With no transition, the locked snapshot remains current for this activation transaction.
    return new Decision(
        transitions == 0 ? row : quizzes.snapshot(quiz, activation).orElseThrow().row(),
        decision,
        current);
  }

  private Map<String, Object> question(Map<String, Object> quiz) {
    return quiz.get("current_question_id") == null
        ? null
        : questions
            .lockSnapshot((UUID) quiz.get("current_question_id"), (UUID) quiz.get("id"))
            .orElseThrow()
            .row();
  }

  public void open(
      UUID activation,
      UUID quiz,
      UUID question,
      Instant opened,
      String mode,
      Integer seconds,
      boolean historical) {
    Instant deadline = "QUESTION".equals(mode) ? opened.plusSeconds(seconds) : null;
    questions.open(question, quiz, activation, opened, deadline, historical);
    quizzes.current(quiz, question);
    cohorts.open(question, activation, opened);
    QuizAudit.afterCommit(
        audit.quiz(quiz), question, "QUESTION_OPENED", historical ? "RECOVERY" : "OPENED");
  }

  public void close(UUID question, Instant closed, String reason) {
    questions.close(question, closed, reason);
    QuizAudit.afterCommit(audit.question(question), question, "QUESTION_CLOSED", reason);
  }

  public void finish(UUID quiz, Instant completed, String reason) {
    quizzes.finish(quiz, completed, reason);
    QuizAudit.afterCommit(audit.quiz(quiz), null, "QUIZ_COMPLETED", reason);
  }

  private void bump(UUID quiz) {
    quizzes.bump(quiz);
  }

  private static Instant instant(Object value) {
    return (Instant) value;
  }

  private static boolean due(Object value, Instant decision) {
    return value != null && !decision.isBefore(instant(value));
  }
}
