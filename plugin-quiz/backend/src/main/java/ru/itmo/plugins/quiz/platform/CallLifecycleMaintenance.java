package ru.itmo.plugins.quiz.platform;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;
import org.springframework.transaction.support.TransactionTemplate;
import ru.itmo.plugins.quiz.application.QuizTime;
import ru.itmo.plugins.quiz.persistence.ActivationRepository;
import ru.itmo.plugins.quiz.persistence.ActivationSnapshot;
import ru.itmo.plugins.quiz.persistence.QuizLifecycleRepository;
import ru.itmo.plugins.quiz.realtime.MutationNotice;
import ru.itmo.plugins.quiz.runtime.SingletonFence;

/** Durable lifecycle observation survives SDK deactivation, missing room and process restarts. */
public final class CallLifecycleMaintenance {
  private final ActivationRepository activations;
  private final QuizLifecycleRepository lifecycle;
  private final TransactionTemplate transactions;
  private final MeetContextClient meet;
  private final QuizTime time;
  private final SingletonFence fence;
  private final Consumer<MutationNotice> notifications;
  private final Consumer<UUID> closeSubscription;

  public CallLifecycleMaintenance(
      ActivationRepository activations,
      QuizLifecycleRepository lifecycle,
      TransactionTemplate transactions,
      MeetContextClient meet,
      QuizTime time,
      SingletonFence fence,
      Consumer<MutationNotice> notifications,
      Consumer<UUID> closeSubscription) {
    this.activations = activations;
    this.lifecycle = lifecycle;
    this.transactions = transactions;
    this.meet = meet;
    this.time = time;
    this.fence = fence;
    this.notifications = notifications;
    this.closeSubscription = closeSubscription;
  }

  public List<UUID> due(int limit) {
    if (!fence.isRunning()) return List.of();
    return activations.due(
        time.now().minusSeconds(60), org.springframework.data.domain.PageRequest.of(0, limit));
  }

  public void observe(UUID activation) {
    if (!fence.isRunning()) return;
    var before =
        activations.snapshot(activation).filter(a -> a.callEndConfirmedAt() == null).stream()
            .map(ActivationSnapshot::row)
            .toList();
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
            var locked = activations.lock(activation);
            if (fence.isRunning() && locked.isPresent())
              activations.checked(activation, time.now());
          });
      throw unavailable;
    }
    if (!fence.isRunning()) return;
    transactions.executeWithoutResult(
        status -> {
          var rows = activations.lock(activation).stream().map(a -> a.snapshot().row()).toList();
          if (!fence.isRunning() || rows.isEmpty()) return;
          var row = rows.getFirst();
          if (row.get("call_end_confirmed_at") != null
              || !call.equals(row.get("call_id"))
              || (row.get("room_id") != null
                  && observation.roomId() != null
                  && !Objects.equals(row.get("room_id"), observation.roomId()))) return;
          var confirmed = time.now();
          if ("ENDED".equals(observation.state())) {
            ActivationService.cancelQuizzes(lifecycle, activation, "CALL_ENDED");
            activations.confirmEnd(
                activation,
                confirmed,
                observation.endedAt() == null ? confirmed : observation.endedAt(),
                observation.roomId());
            MutationNotice.afterCommit(
                notice -> {
                  notifications.accept(notice);
                  closeSubscription.accept(activation);
                },
                new MutationNotice(activation, null, false, true));
          } else {
            activations.observed(activation, confirmed, observation.roomId());
          }
        });
  }

  public int purge(int limit) {
    if (!fence.isRunning()) return 0;
    var threshold = time.now().minus(Duration.ofHours(24));
    int removed = 0;
    var due =
        activations.retained(threshold, org.springframework.data.domain.PageRequest.of(0, limit));
    for (UUID activation : due) {
      if (!fence.isRunning()) break;
      boolean deleted =
          Boolean.TRUE.equals(
              transactions.execute(
                  status -> {
                    var locked = activations.lockRetained(activation, threshold);
                    if (!fence.isRunning() || locked.isEmpty()) return false;
                    lifecycle.purge(activation);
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
