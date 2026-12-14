package ru.itmo.plugins.quiz.runtime;

import java.util.UUID;
import java.util.concurrent.*;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import ru.itmo.plugins.quiz.platform.CallLifecycleMaintenance;

/** Small bounded scheduler, independent of browser grants, SDK subscriptions and activation status. */
@Component
public final class RecoveryMaintenanceWorker implements SmartLifecycle {
  private final CallLifecycleMaintenance lifecycle;
  private final SingletonFence fence;
  private final io.micrometer.core.instrument.MeterRegistry metrics;
  private final java.util.Set<UUID> pending = ConcurrentHashMap.newKeySet();
  private ThreadPoolExecutor observations;
  private ScheduledExecutorService clock;
  private volatile boolean running;

  public RecoveryMaintenanceWorker(
      CallLifecycleMaintenance lifecycle,
      SingletonFence fence,
      io.micrometer.core.instrument.MeterRegistry metrics) {
    this.lifecycle = lifecycle;
    this.fence = fence;
    this.metrics = metrics;
    metrics.gauge("quiz.lifecycle.pending", pending, java.util.Set::size);
  }

  @Override
  public synchronized void start() {
    if (running) return;
    running = true;
    observations =
        new ThreadPoolExecutor(
            4,
            4,
            0,
            TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(32),
            Thread.ofPlatform().daemon().name("quiz-lifecycle-", 0).factory(),
            new ThreadPoolExecutor.AbortPolicy());
    clock =
        Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon().name("quiz-maintenance").factory());
    clock.scheduleWithFixedDelay(this::sweep, 0, 1, TimeUnit.SECONDS);
  }

  public void sweep() {
    if (!running) return;
    if (!fence.isRunning()) {
      stop();
      return;
    }
    try {
      for (UUID activation : lifecycle.due(32)) {
        if (!running || !fence.isRunning()) return;
        if (!pending.add(activation)) continue;
        try {
          observations.execute(
              () -> {
                try {
                  if (running && fence.isRunning()) lifecycle.observe(activation);
                } catch (RuntimeException failure) {
                  metrics.counter("quiz.lifecycle.observations", "outcome", "failed").increment();
                } finally {
                  pending.remove(activation);
                }
              });
        } catch (RejectedExecutionException full) {
          pending.remove(activation);
          metrics.counter("quiz.lifecycle.rejected").increment();
        }
      }
      metrics.counter("quiz.retention.removed").increment(lifecycle.purge(32));
    } catch (RuntimeException failure) {
      metrics.counter("quiz.lifecycle.sweeps", "outcome", "failed").increment();
    }
  }

  @Override
  public synchronized void stop() {
    running = false;
    if (clock != null) clock.shutdownNow();
    if (observations != null) observations.shutdownNow();
    pending.clear();
  }

  @Override
  public boolean isRunning() {
    return running;
  }

  @Override
  public int getPhase() {
    return 30;
  }
}
