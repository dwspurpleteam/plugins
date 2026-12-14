package ru.itmo.plugins.quiz.platform;

import java.util.UUID;
import org.springframework.transaction.support.TransactionTemplate;
import ru.itmo.plugins.quiz.persistence.ActivationRepository;
import ru.itmo.plugins.quiz.persistence.ActivationSnapshot;
import ru.itmo.plugins.quiz.persistence.CohortRepository;
import ru.itmo.plugins.quiz.persistence.MemberEntity;
import ru.itmo.plugins.quiz.persistence.MemberRepository;
import ru.itmo.plugins.quiz.persistence.PostgresClock;
import ru.itmo.plugins.quiz.persistence.QuizLifecycleRepository;
import ru.itmo.plugins.quiz.persistence.QuizRepository;

/** Trusted derived projection only; it never replaces per-request user authorization. */
public final class RosterReconciler {
  private java.util.function.Consumer<ru.itmo.plugins.quiz.realtime.MutationNotice> notifications =
      ignored -> {};

  public void notifications(
      java.util.function.Consumer<ru.itmo.plugins.quiz.realtime.MutationNotice> publisher) {
    notifications = publisher;
  }

  private final MeetContextClient meet;
  private final ActivationRepository activations;
  private final MemberRepository memberRepository;
  private final QuizRepository quizzes;
  private final CohortRepository cohorts;
  private final QuizLifecycleRepository lifecycleRepository;
  private final PostgresClock clock;
  private final TransactionTemplate transactions;
  private final ru.itmo.plugins.quiz.runtime.SingletonFence fence;
  private final ru.itmo.plugins.quiz.application.QuizTimers timers;

  public RosterReconciler(
      MeetContextClient meet,
      ActivationRepository activations,
      MemberRepository memberRepository,
      QuizRepository quizzes,
      CohortRepository cohorts,
      QuizLifecycleRepository lifecycleRepository,
      PostgresClock clock,
      TransactionTemplate transactions,
      ru.itmo.plugins.quiz.runtime.SingletonFence fence,
      ru.itmo.plugins.quiz.application.QuizTimers timers) {
    this.meet = meet;
    this.activations = activations;
    this.memberRepository = memberRepository;
    this.quizzes = quizzes;
    this.cohorts = cohorts;
    this.lifecycleRepository = lifecycleRepository;
    this.clock = clock;
    this.transactions = transactions;
    this.fence = fence;
    this.timers = timers;
  }

  public void reconcile(UUID activationId) {
    if (!fence.isRunning()) return;
    var rows =
        activations.snapshot(activationId).filter(x -> !"STOPPED".equals(x.status())).stream()
            .map(ActivationSnapshot::row)
            .toList();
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
            var locked = activations.lock(activationId).orElseThrow().snapshot().row();
            if (!fence.isRunning()
                || "STOPPED".equals(locked.get("status"))
                || ((Number) locked.get("generation")).longValue() != generation) return;
            ActivationService.cancelQuizzes(lifecycleRepository, activationId, "CALL_ENDED");
            ru.itmo.plugins.quiz.realtime.MutationNotice.afterCommit(
                notifications,
                new ru.itmo.plugins.quiz.realtime.MutationNotice(activationId, null, false, true));
            activations.endFromRoster(
                activationId,
                generation,
                clock.now(),
                lifecycle.endedAt() == null ? timers.now() : lifecycle.endedAt());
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
          var locked = activations.lock(activationId).orElseThrow().snapshot().row();
          if ("STOPPED".equals(locked.get("status"))
              || ((Number) locked.get("generation")).longValue() != generation
              || snapshot.version() <= ((Number) locked.get("roster_version")).longValue()) return;
          if (locked.get("room_id") != null && !snapshot.roomId().equals(locked.get("room_id")))
            throw new IllegalStateException("Roster binding mismatch");
          timers.catchUpWithinActivation(activationId);
          memberRepository.absent(activationId);
          var existing =
              memberRepository.existing(activationId, members.keySet()).stream()
                  .collect(java.util.stream.Collectors.toMap(m -> m.subjectId, m -> m));
          var updated =
              members.values().stream()
                  .map(
                      member -> {
                        var entity = existing.getOrDefault(member.subjectId(), new MemberEntity());
                        entity.activationId = activationId;
                        entity.subjectId = member.subjectId();
                        entity.participantIdentity = member.participantIdentity();
                        entity.memberRole = member.role();
                        entity.present = true;
                        entity.observedAt = snapshot.capturedAt();
                        return entity;
                      })
                  .toList();
          memberRepository.saveAllAndFlush(updated);
          activations.roster(
              activationId, snapshot.roomId(), snapshot.version(), snapshot.capturedAt());
          quizzes.lockRunningSnapshots(activationId);
          int admitted = cohorts.reconcile(activationId);
          if (admitted > 0) quizzes.cohortChanged(activationId);
          ru.itmo.plugins.quiz.realtime.MutationNotice.afterCommit(
              notifications,
              new ru.itmo.plugins.quiz.realtime.MutationNotice(activationId, null, true, false));
        });
  }
}
