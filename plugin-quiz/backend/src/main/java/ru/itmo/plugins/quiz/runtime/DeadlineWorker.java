package ru.itmo.plugins.quiz.runtime;

import java.util.UUID;
import java.util.concurrent.*;
import org.springframework.context.SmartLifecycle;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import ru.itmo.plugins.quiz.application.QuizTimers;

/** No scheduled task per question. Indexed, bounded sweep; every candidate is rechecked under lock. */
@Component
public final class DeadlineWorker implements SmartLifecycle {
  private final JdbcTemplate jdbc;
  private final QuizTimers timers;
  private final SingletonFence fence;
  private final io.micrometer.core.instrument.MeterRegistry metrics;
  private ScheduledExecutorService executor;
  private volatile boolean running;

  public DeadlineWorker(
      JdbcTemplate jdbc,
      QuizTimers timers,
      SingletonFence fence,
      io.micrometer.core.instrument.MeterRegistry metrics) {
    this.jdbc = jdbc;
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
      var now = java.sql.Timestamp.from(timers.now());
      var due =
          jdbc.queryForList(
              """
                SELECT activation_id,quiz_deadline AS due FROM quiz WHERE state='RUNNING' AND quiz_deadline<=?
                UNION ALL SELECT q.activation_id,p.deadline AS due FROM question p JOIN quiz q ON q.id=p.quiz_id
                WHERE q.state='RUNNING' AND p.state='OPEN' AND p.deadline<=?
                ORDER BY due,activation_id LIMIT 32
                """,
              now,
              now);
      long budget = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(200);
      for (var row : due) {
        if (!running || !fence.isRunning() || System.nanoTime() > budget) break;
        metrics
            .summary("quiz.deadline.lag.seconds")
            .record(
                Math.max(
                    0,
                    java.time.Duration.between(
                                ((java.sql.Timestamp) row.get("due")).toInstant(), now.toInstant())
                            .toMillis()
                        / 1000.0));
        timers.catchUpActivation((UUID) row.get("activation_id"));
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
