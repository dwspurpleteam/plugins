package ru.itmo.plugins.quiz.platform;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** Trusted derived projection only; it never replaces per-request user authorization. */
public final class RosterReconciler {
  private java.util.function.Consumer<ru.itmo.plugins.quiz.realtime.MutationNotice> notifications =
      ignored -> {};

  public void notifications(
      java.util.function.Consumer<ru.itmo.plugins.quiz.realtime.MutationNotice> publisher) {
    notifications = publisher;
  }

  private final MeetContextClient meet;
  private final JdbcTemplate jdbc;
  private final TransactionTemplate transactions;
  private final ru.itmo.plugins.quiz.runtime.SingletonFence fence;
  private final ru.itmo.plugins.quiz.application.QuizTimers timers;

  public RosterReconciler(
      MeetContextClient meet,
      JdbcTemplate jdbc,
      TransactionTemplate transactions,
      ru.itmo.plugins.quiz.runtime.SingletonFence fence,
      ru.itmo.plugins.quiz.application.QuizTimers timers) {
    this.meet = meet;
    this.jdbc = jdbc;
    this.transactions = transactions;
    this.fence = fence;
    this.timers = timers;
  }

  public void reconcile(UUID activationId) {
    if (!fence.isRunning()) return;
    var rows =
        jdbc.queryForList(
            "SELECT call_id,room_id,generation FROM activation WHERE id=? AND status <> 'STOPPED'",
            activationId);
    if (rows.size() != 1) return;
    var before = rows.getFirst();
    String call = (String) before.get("call_id");
    String room = (String) before.get("room_id");
    long generation = ((Number) before.get("generation")).longValue();
        // All network I/O precedes the PostgreSQL transaction and lock.
        var lifecycle = meet.lifecycle(activationId, call, room);
    if (!fence.isRunning()) return;
    if ("ENDED".equals(lifecycle.state())) {
      transactions.executeWithoutResult(
          status -> {
            var locked =
                jdbc.queryForMap(
                    "SELECT status,generation FROM activation WHERE id=? FOR UPDATE", activationId);
            if (!fence.isRunning()
                || "STOPPED".equals(locked.get("status"))
                || ((Number) locked.get("generation")).longValue() != generation) return;
            ActivationService.cancelQuizzes(jdbc, activationId, "CALL_ENDED");
            ru.itmo.plugins.quiz.realtime.MutationNotice.afterCommit(
                notifications,
                new ru.itmo.plugins.quiz.realtime.MutationNotice(activationId, null, false, true));
            jdbc.update(
                """
                UPDATE activation SET status='STOPPED',sdk_status='STOPPED',stopped_at=clock_timestamp(),
                    call_end_confirmed_at=COALESCE(call_end_confirmed_at,?),generation=generation+1
                WHERE id=? AND generation=? AND status <> 'STOPPED'
                """,
                java.sql.Timestamp.from(
                    lifecycle.endedAt() == null ? timers.now() : lifecycle.endedAt()),
                activationId,
                generation);
          });
      return;
    }
    var snapshot = meet.roster(activationId, lifecycle.roomId(), call);
    if (!fence.isRunning()) return;
    var members = new java.util.TreeMap<String, MeetContextClient.Member>();
    for (var member : snapshot.members()) {
      members.merge(
          member.subjectId(),
          member,
          (left, right) ->
              new MeetContextClient.Member(
                  left.subjectId(),
                  left.participantIdentity().compareTo(right.participantIdentity()) <= 0
                      ? left.participantIdentity()
                      : right.participantIdentity(),
                  "speaker".equals(left.role()) || "speaker".equals(right.role())
                      ? "speaker"
                      : "moderator"));
    }
    transactions.executeWithoutResult(
        status -> {
          if (!fence.isRunning()) throw new IllegalStateException("Runtime fence unavailable");
          var locked =
              jdbc.queryForMap(
                  "SELECT status,generation,roster_version,room_id FROM activation WHERE id=? FOR UPDATE",
                  activationId);
          if ("STOPPED".equals(locked.get("status"))
              || ((Number) locked.get("generation")).longValue() != generation
              || snapshot.version() <= ((Number) locked.get("roster_version")).longValue()) return;
          if (locked.get("room_id") != null && !snapshot.roomId().equals(locked.get("room_id")))
            throw new IllegalStateException("Roster binding mismatch");
          timers.catchUpWithinActivation(activationId);
          jdbc.update(
              "UPDATE activation_member SET present=false WHERE activation_id=?", activationId);
          for (var member : members.values()) {
            jdbc.update(
                """
                    INSERT INTO activation_member(activation_id,subject_id,participant_identity,member_role,present,observed_at)
                    VALUES (?,?,?,?,true,?) ON CONFLICT(activation_id,subject_id) DO UPDATE SET
                    participant_identity=EXCLUDED.participant_identity,member_role=EXCLUDED.member_role,present=true,observed_at=EXCLUDED.observed_at
                    """,
                activationId,
                member.subjectId(),
                member.participantIdentity(),
                member.role(),
                java.sql.Timestamp.from(snapshot.capturedAt()));
          }
          jdbc.update(
              "UPDATE activation SET room_id=?,roster_version=?,roster_observed_at=? WHERE id=?",
              snapshot.roomId(),
              snapshot.version(),
              java.sql.Timestamp.from(snapshot.capturedAt()),
              activationId);
          jdbc.queryForList(
              "SELECT id FROM quiz WHERE activation_id=? AND state='RUNNING' FOR UPDATE",
              activationId);
          int admitted =
              jdbc.update(
                  """
                INSERT INTO question_participant(question_id,subject_id)
                SELECT question.id,member.subject_id FROM question JOIN quiz ON quiz.id=question.quiz_id
                JOIN activation_member member ON member.activation_id=quiz.activation_id
                WHERE quiz.activation_id=? AND quiz.state='RUNNING' AND question.state='OPEN' AND member.present=true
                ON CONFLICT DO NOTHING
                """,
                  activationId);
          if (admitted > 0)
            jdbc.update(
                "UPDATE quiz SET state_version=state_version+1 WHERE activation_id=? AND state='RUNNING'",
                activationId);
          ru.itmo.plugins.quiz.realtime.MutationNotice.afterCommit(
              notifications,
              new ru.itmo.plugins.quiz.realtime.MutationNotice(activationId, null, true, false));
        });
  }
}
