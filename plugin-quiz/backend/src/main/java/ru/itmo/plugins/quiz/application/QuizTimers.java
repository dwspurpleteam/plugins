package ru.itmo.plugins.quiz.application;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import java.util.function.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import ru.itmo.plugins.quiz.platform.LaunchPrincipal;
import ru.itmo.plugins.quiz.realtime.MutationNotice;

/** One deadline algorithm for worker, request guards, reads and roster reconciliation. */
public final class QuizTimers {
  public record Decision(Map<String, Object> quiz, Instant time) {}

  private final JdbcTemplate jdbc;
  private final TransactionTemplate transactions;
  private final QuizTime time;
  private final Consumer<MutationNotice> notifications;
  private final BooleanSupplier fence;

  public QuizTimers(
      JdbcTemplate jdbc,
      TransactionTemplate transactions,
      QuizTime time,
      Consumer<MutationNotice> notifications,
      BooleanSupplier fence) {
    this.jdbc = jdbc;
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
          var rows =
              jdbc.queryForList(
                  "SELECT status,call_id,room_id FROM activation WHERE id=? FOR UPDATE",
                  principal.activationId());
          if (rows.size() != 1
              || !"ACTIVE".equals(rows.getFirst().get("status"))
              || !principal.callId().equals(rows.getFirst().get("call_id"))
              || !principal.roomId().equals(rows.getFirst().get("room_id")))
            throw new QuizFailure(404, "ACTIVATION_BINDING_MISMATCH");
          if (!principal.expiresAt().isAfter(Instant.now()))
            throw new QuizFailure(401, "GRANT_EXPIRED");
          catchUpWithinActivation(principal.activationId());
        });
  }

  public void catchUpActivation(UUID activation) {
    transactions.executeWithoutResult(
        status -> {
          var rows =
              jdbc.queryForList("SELECT status FROM activation WHERE id=? FOR UPDATE", activation);
          if (rows.size() == 1 && "ACTIVE".equals(rows.getFirst().get("status")))
            catchUpWithinActivation(activation);
        });
  }
    /** Caller holds activation lock. Never apply fresh roster before this historical progression. */
    public void catchUpWithinActivation(UUID activation) {
    for (var row :
        jdbc.queryForList(
            "SELECT id FROM quiz WHERE activation_id=? AND state='RUNNING' ORDER BY id FOR UPDATE",
            activation)) advanceLocked(activation, (UUID) row.get("id"));
  }

  public Decision advanceLocked(UUID activation, UUID quiz) {
    if (!fence.getAsBoolean()) throw new QuizFailure(503, "RUNTIME_UNAVAILABLE");
    var row =
        jdbc.queryForMap(
            "SELECT * FROM quiz WHERE id=? AND activation_id=? FOR UPDATE", quiz, activation);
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
              jdbc.queryForList(
                  "SELECT id FROM question WHERE quiz_id=? AND ordinal>? ORDER BY ordinal LIMIT 1 FOR UPDATE",
                  quiz,
                  current.get("ordinal"));
          if (next.isEmpty()) {
            finish(quiz, deadline, "TIME_EXPIRED");
            bump(quiz);
            transitions++;
            break;
          }
          open(
              activation,
              quiz,
              (UUID) next.getFirst().get("id"),
              deadline,
              (String) row.get("timer_mode"),
              ((Number) row.get("seconds")).intValue(),
              true);
          bump(quiz);
          transitions++;
          current =
              jdbc.queryForMap(
                  "SELECT * FROM question WHERE id=? FOR UPDATE", next.getFirst().get("id"));
          if (transitions > 1000) throw new QuizFailure(503, "INVALID_TIMER_STATE");
        }
      }
    }
    if (transitions > 0)
      MutationNotice.afterCommit(notifications, new MutationNotice(activation, null, false, false));
    return new Decision(jdbc.queryForMap("SELECT * FROM quiz WHERE id=?", quiz), decision);
  }

  private Map<String, Object> question(Map<String, Object> quiz) {
    return quiz.get("current_question_id") == null
        ? null
        : jdbc.queryForMap(
            "SELECT * FROM question WHERE id=? AND quiz_id=? FOR UPDATE",
            quiz.get("current_question_id"),
            quiz.get("id"));
  }

  public void open(
      UUID activation,
      UUID quiz,
      UUID question,
      Instant opened,
      String mode,
      Integer seconds,
      boolean historical) {
    Timestamp deadline =
        "QUESTION".equals(mode) ? Timestamp.from(opened.plusSeconds(seconds)) : null;
    jdbc.update(
        """
            UPDATE question SET state='OPEN',opened_at=?,deadline=?,cohort_observed_at=a.roster_observed_at,
                cohort_basis=CASE WHEN NOT ? AND a.roster_observed_at > ?::timestamptz-interval '10 seconds' THEN 'OBSERVED' ELSE 'RECOVERY_LAST_KNOWN' END
            FROM activation a WHERE question.id=? AND question.quiz_id=? AND a.id=?
            """,
        Timestamp.from(opened),
        deadline,
        historical,
        Timestamp.from(opened),
        question,
        quiz,
        activation);
    jdbc.update("UPDATE quiz SET current_question_id=? WHERE id=?", question, quiz);
    jdbc.update(
        """
            INSERT INTO question_participant(question_id,subject_id,admitted_at)
            SELECT ?,subject_id,? FROM activation_member WHERE activation_id=? AND present=true ON CONFLICT DO NOTHING
            """,
        question,
        Timestamp.from(opened),
        activation);
    QuizAudit.afterCommit(
        jdbc, quiz, question, "QUESTION_OPENED", historical ? "RECOVERY" : "OPENED");
  }

  public void close(UUID question, Instant closed, String reason) {
    jdbc.update(
        "UPDATE question SET state='CLOSED',closed_at=?,deadline=NULL,close_reason=? WHERE id=?",
        Timestamp.from(closed),
        reason,
        question);
    QuizAudit.afterCommit(jdbc, null, question, "QUESTION_CLOSED", reason);
  }

  public void finish(UUID quiz, Instant completed, String reason) {
    jdbc.update(
        "UPDATE quiz SET state='COMPLETED',completed_at=?,quiz_deadline=NULL,end_reason=? WHERE id=?",
        Timestamp.from(completed),
        reason,
        quiz);
    QuizAudit.afterCommit(jdbc, quiz, null, "QUIZ_COMPLETED", reason);
  }

  private void bump(UUID quiz) {
    jdbc.update(
        "UPDATE quiz SET control_version=control_version+1,state_version=state_version+1 WHERE id=?",
        quiz);
  }

  private static Instant instant(Object value) {
    return ((Timestamp) value).toInstant();
  }

  private static boolean due(Object value, Instant decision) {
    return value != null && !decision.isBefore(instant(value));
  }
}
