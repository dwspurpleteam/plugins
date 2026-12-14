package ru.itmo.plugins.quiz.platform;

import java.sql.Timestamp;
import java.time.Duration;
import java.util.*;
import java.util.function.Consumer;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import ru.itmo.plugins.quiz.application.QuizTime;
import ru.itmo.plugins.quiz.realtime.MutationNotice;
import ru.itmo.plugins.quiz.runtime.SingletonFence;

/** Durable lifecycle observation survives SDK deactivation, missing room and process restarts. */
public final class CallLifecycleMaintenance {
  private final JdbcTemplate jdbc;
  private final TransactionTemplate transactions;
  private final MeetContextClient meet;
  private final QuizTime time;
  private final SingletonFence fence;
  private final Consumer<MutationNotice> notifications;
  private final Consumer<UUID> closeSubscription;

  public CallLifecycleMaintenance(
      JdbcTemplate jdbc,
      TransactionTemplate transactions,
      MeetContextClient meet,
      QuizTime time,
      SingletonFence fence,
      Consumer<MutationNotice> notifications,
      Consumer<UUID> closeSubscription) {
    this.jdbc = jdbc;
    this.transactions = transactions;
    this.meet = meet;
    this.time = time;
    this.fence = fence;
    this.notifications = notifications;
    this.closeSubscription = closeSubscription;
  }

  public List<UUID> due(int limit) {
    if (!fence.isRunning()) return List.of();
    return jdbc.queryForList(
        """
            SELECT id FROM activation WHERE call_end_confirmed_at IS NULL
                AND (lifecycle_checked_at IS NULL OR lifecycle_checked_at<=?)
            ORDER BY lifecycle_checked_at NULLS FIRST,created_at,id LIMIT ?
            """,
        UUID.class,
        Timestamp.from(time.now().minusSeconds(60)),
        limit);
  }

  public void observe(UUID activation) {
    if (!fence.isRunning()) return;
    var before =
        jdbc.queryForList(
            "SELECT call_id,room_id FROM activation WHERE id=? AND call_end_confirmed_at IS NULL",
            activation);
    if (before.isEmpty()) return;
    String call = (String) before.getFirst().get("call_id"),
        room = (String) before.getFirst().get("room_id");
    MeetContextClient.Lifecycle observation;
    try {
      observation = meet.lifecycle(activation, call, room);
    } // Never invoke Meet while holding a SQL lock/transaction.
        catch (RuntimeException unavailable) {
      transactions.executeWithoutResult(
          status -> {
            var rows =
                jdbc.queryForList("SELECT id FROM activation WHERE id=? FOR UPDATE", activation);
            if (fence.isRunning() && !rows.isEmpty())
              jdbc.update(
                  "UPDATE activation SET lifecycle_checked_at=? WHERE id=? AND call_end_confirmed_at IS NULL",
                  Timestamp.from(time.now()),
                  activation);
          });
      throw unavailable;
    }
    if (!fence.isRunning()) return;
    transactions.executeWithoutResult(
        status -> {
          var rows =
              jdbc.queryForList("SELECT * FROM activation WHERE id=? FOR UPDATE", activation);
          if (!fence.isRunning() || rows.isEmpty()) return;
          var row = rows.getFirst();
          if (row.get("call_end_confirmed_at") != null
              || !call.equals(row.get("call_id"))
              || (row.get("room_id") != null
                  && observation.roomId() != null
                  && !Objects.equals(row.get("room_id"), observation.roomId()))) return;
          var confirmed = time.now();
          if ("ENDED".equals(observation.state())) {
            ActivationService.cancelQuizzes(jdbc, activation, "CALL_ENDED");
            jdbc.update(
                """
                    UPDATE activation SET status='STOPPED',sdk_status='STOPPED',stopped_at=coalesce(stopped_at,?),
                        generation=generation+CASE WHEN status='STOPPED' THEN 0 ELSE 1 END,
                        call_end_confirmed_at=?,lifecycle_checked_at=?,room_id=coalesce(room_id,?) WHERE id=?
                    """,
                Timestamp.from(confirmed),
                Timestamp.from(observation.endedAt() == null ? confirmed : observation.endedAt()),
                Timestamp.from(confirmed),
                observation.roomId(),
                activation);
            MutationNotice.afterCommit(
                notice -> {
                  notifications.accept(notice);
                  closeSubscription.accept(activation);
                },
                new MutationNotice(activation, null, false, true));
          } else {
            jdbc.update(
                "UPDATE activation SET lifecycle_checked_at=?,room_id=coalesce(room_id,?) WHERE id=?",
                Timestamp.from(confirmed),
                observation.roomId(),
                activation);
          }
        });
  }

  public int purge(int limit) {
    if (!fence.isRunning()) return 0;
    var threshold = time.now().minus(Duration.ofHours(24));
    int removed = 0;
    var due =
        jdbc.queryForList(
            "SELECT id FROM activation WHERE status='STOPPED' AND call_end_confirmed_at<=? ORDER BY call_end_confirmed_at,id LIMIT ?",
            UUID.class,
            Timestamp.from(threshold),
            limit);
    for (UUID activation : due) {
      if (!fence.isRunning()) break;
      boolean deleted =
          Boolean.TRUE.equals(
              transactions.execute(
                  status -> {
                    var rows =
                        jdbc.queryForList(
                            "SELECT id FROM activation WHERE id=? AND status='STOPPED' AND call_end_confirmed_at<=? FOR UPDATE SKIP LOCKED",
                            activation,
                            Timestamp.from(threshold));
                    if (!fence.isRunning() || rows.isEmpty()) return false;
                    jdbc.queryForList(
                        "SELECT id FROM quiz WHERE activation_id=? ORDER BY id FOR UPDATE",
                        activation);
                    jdbc.queryForList(
                        "SELECT p.id FROM question p JOIN quiz q ON q.id=p.quiz_id WHERE q.activation_id=? ORDER BY q.id,p.ordinal FOR UPDATE OF p",
                        activation);
                // Remove accepted answers first: selection -> option FK intentionally forbids deleting live keys.
                jdbc.update(
                        "DELETE FROM answer a USING question p,quiz q WHERE a.question_id=p.id AND p.quiz_id=q.id AND q.activation_id=?",
                        activation);
                    jdbc.update("DELETE FROM command_receipt WHERE activation_id=?", activation);
                    jdbc.update(
                        "UPDATE quiz SET current_question_id=NULL WHERE activation_id=?",
                        activation);
                    jdbc.update(
                        "DELETE FROM activation WHERE id=?",
                        activation); // Remaining children cascade, never room templates.
                return true;
                  }));
      if (deleted) {
        removed++;
        closeSubscription.accept(activation);
      }
    }
    return removed;
  }
}
