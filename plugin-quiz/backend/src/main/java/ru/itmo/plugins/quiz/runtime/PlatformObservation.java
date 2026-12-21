package ru.itmo.plugins.quiz.runtime;

import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import ru.itmo.plugins.quiz.persistence.ObservationRepository;

/** Cached diagnostic gauges only; these values are never used for identity or authorization. */
@Component
public final class PlatformObservation implements SmartLifecycle {
  private final ObservationRepository observation;
  private final SingletonFence fence;
  private final io.micrometer.core.instrument.MeterRegistry metrics;
  private final AtomicLong active = new AtomicLong(),
      degraded = new AtomicLong(),
      rosterAge = new AtomicLong(),
      unconfirmedAge = new AtomicLong(),
      lockWaiters = new AtomicLong();
  private ScheduledExecutorService executor;
  private volatile boolean running;

  public PlatformObservation(
      ObservationRepository observation,
      SingletonFence fence,
      io.micrometer.core.instrument.MeterRegistry metrics) {
    this.observation = observation;
    this.fence = fence;
    this.metrics = metrics;
    metrics.gauge("quiz.activations.active", active);
    metrics.gauge("quiz.activations.degraded", degraded);
    metrics.gauge("quiz.roster.oldest.age.seconds", rosterAge);
    metrics.gauge("quiz.lifecycle.oldest.unconfirmed.seconds", unconfirmedAge);
    metrics.gauge("quiz.db.lock.waiters", lockWaiters);
  }

  @Override
  public synchronized void start() {
    if (running) return;
    running = true;
    executor =
        Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon().name("quiz-observation").factory());
    executor.scheduleWithFixedDelay(this::observe, 0, 5, TimeUnit.SECONDS);
  }

  private void observe() {
    if (!running) return;
    if (!fence.isRunning()) {
      stop();
      return;
    }
    try {
      var rows = observation.metrics();
      active.set(rows.getActive());
      degraded.set(rows.getDegraded());
      rosterAge.set(rows.getRosterAge());
      unconfirmedAge.set(rows.getUnknownAge());
      lockWaiters.set(observation.lockWaiters());
    } catch (RuntimeException failure) {
      metrics.counter("quiz.observation.failures").increment();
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
    return 35;
  }
}
