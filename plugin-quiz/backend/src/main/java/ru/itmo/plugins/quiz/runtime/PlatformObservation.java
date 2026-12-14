package ru.itmo.plugins.quiz.runtime;

import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.context.SmartLifecycle;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Cached diagnostic gauges only; these values are never used for identity or authorization. */
@Component
public final class PlatformObservation implements SmartLifecycle {
  private final JdbcTemplate jdbc;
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
      JdbcTemplate jdbc,
      SingletonFence fence,
      io.micrometer.core.instrument.MeterRegistry metrics) {
    this.jdbc = jdbc;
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
      var rows =
          jdbc.queryForMap(
              """
                SELECT count(*) FILTER(WHERE status<>'STOPPED') AS active,
                    count(*) FILTER(WHERE status<>'STOPPED' AND sdk_status<>'CONNECTED') AS degraded,
                    coalesce(max(greatest(0,extract(epoch FROM clock_timestamp()-coalesce(roster_observed_at,created_at)))) FILTER(WHERE status<>'STOPPED'),0)::bigint AS roster_age,
                    coalesce(max(greatest(0,extract(epoch FROM clock_timestamp()-stopped_at))) FILTER(WHERE status='STOPPED' AND call_end_confirmed_at IS NULL),0)::bigint AS unknown_age
                FROM activation
                """);
      active.set(((Number) rows.get("active")).longValue());
      degraded.set(((Number) rows.get("degraded")).longValue());
      rosterAge.set(((Number) rows.get("roster_age")).longValue());
      unconfirmedAge.set(((Number) rows.get("unknown_age")).longValue());
      lockWaiters.set(
          jdbc.queryForObject(
              "SELECT count(*) FROM pg_stat_activity WHERE usename=current_user AND wait_event_type='Lock'",
              Long.class));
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
