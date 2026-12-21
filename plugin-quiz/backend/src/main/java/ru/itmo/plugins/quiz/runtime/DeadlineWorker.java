package ru.itmo.plugins.quiz.runtime;

import java.util.concurrent.*;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import ru.itmo.plugins.quiz.application.QuizTimers;
import ru.itmo.plugins.quiz.persistence.DeadlineRepository;

/**
 * No scheduled task per question. Indexed, bounded sweep; every candidate is rechecked under lock.
 */
@Component
public final class DeadlineWorker implements SmartLifecycle {
  private final DeadlineRepository deadlines;
  private final QuizTimers timers;
  private final SingletonFence fence;
  private final io.micrometer.core.instrument.MeterRegistry metrics;
  private ScheduledExecutorService executor;
  private volatile boolean running;

  public DeadlineWorker(
      DeadlineRepository deadlines,
      QuizTimers timers,
      SingletonFence fence,
      io.micrometer.core.instrument.MeterRegistry metrics) {
    this.deadlines = deadlines;
    this.timers = timers;
    this.fence = fence;
    this.metrics = metrics;
  }

  @Override
  public synchronized void start() {
    if (running) return;
    running = true;
    executor =
        Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon().name("quiz-deadlines").factory());
    executor.scheduleWithFixedDelay(this::sweep, 0, 250, TimeUnit.MILLISECONDS);
  }

  public void sweep() {
    if (!running) return;
    if (!fence.isRunning()) {
      stop();
      return;
    }
    try {
      var now = timers.now();
      var due = deadlines.due(now, org.springframework.data.domain.PageRequest.of(0, 32));
      long budget = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(200);
      for (var row : due) {
        if (!running || !fence.isRunning() || System.nanoTime() > budget) break;
        metrics
            .summary("quiz.deadline.lag.seconds")
            .record(Math.max(0, java.time.Duration.between(row.getDue(), now).toMillis() / 1000.0));
        timers.catchUpActivation(row.getActivationId());
      }
    } catch (RuntimeException failure) {
      metrics.counter("quiz.deadline.sweeps", "outcome", "failed").increment();
    }
  }

  @Override
  public synchronized void stop() {
    running = false;
    if (executor != null) executor.shutdownNow();
  }

  @Override
  public boolean isRunning() {
    return running;
  }

  @Override
  public int getPhase() {
    return 25;
  }
}
