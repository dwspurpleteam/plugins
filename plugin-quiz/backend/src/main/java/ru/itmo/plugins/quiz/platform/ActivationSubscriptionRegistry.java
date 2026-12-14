package ru.itmo.plugins.quiz.platform;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import org.springframework.context.SmartLifecycle;
import pluginsdk.CallEvent;
import pluginsdk.EventListener;
import pluginsdk.StreamFailure;
import ru.itmo.plugins.quiz.configuration.QuizProperties;
import ru.itmo.plugins.quiz.runtime.SingletonFence;

/** One generation-bound real SDK subscription per activation; callbacks never run SQL on SDK threads. */
public final class ActivationSubscriptionRegistry implements SmartLifecycle, AutoCloseable {
  private static final class Entry {
    final ActivationService.State state;
    final CompletableFuture<Void> ready = new CompletableFuture<>();
    SdkCallEventSource source;
    int failures;
    volatile boolean retryNeeded;
    String failureCode = "SDK_FAILURE";

    Entry(ActivationService.State state) {
      this.state = state;
    }
  }

  private final Map<UUID, Entry> entries = new HashMap<>();
  private final ActivationService service;
  private final SingletonFence fence;
  private final Consumer<UUID> reconcile;
  private final BiFunction<ActivationService.State, EventListener, SdkCallEventSource> open;
  private final java.util.Set<UUID> dirty = java.util.concurrent.ConcurrentHashMap.newKeySet();
  private ScheduledExecutorService monitor;
  private ThreadPoolExecutor callbacks;
  private volatile boolean running;
  private io.micrometer.core.instrument.MeterRegistry metrics;

  public void metrics(io.micrometer.core.instrument.MeterRegistry metrics) {
    this.metrics = metrics;
    metrics.gauge("quiz.sdk.subscriptions", this, registry -> registry.size());
  }

  private synchronized int size() {
    return entries.size();
  }

  private void count(String outcome) {
    if (metrics != null) metrics.counter("quiz.sdk.attempts", "outcome", outcome).increment();
  }

  public ActivationSubscriptionRegistry(
      ActivationService service,
      SingletonFence fence,
      QuizProperties.StreamApi settings,
      Consumer<UUID> reconcile) {
    this(
        service,
        fence,
        reconcile,
        (state, listener) ->
            new SdkCallEventSource(
                settings,
                state.id(),
                service.credential(state.id(), state.generation()),
                state.callId(),
                listener));
  }

  ActivationSubscriptionRegistry(
      ActivationService service,
      SingletonFence fence,
      Consumer<UUID> reconcile,
      BiFunction<ActivationService.State, EventListener, SdkCallEventSource> open) {
    this.service = service;
    this.fence = fence;
    this.reconcile = reconcile;
    this.open = open;
  }

  @Override
  public synchronized void start() {
    if (running) return;
    if (!fence.isRunning()) throw new IllegalStateException("Runtime fence unavailable");
    service.markRecovering();
    running = true;
    callbacks =
        new ThreadPoolExecutor(
            2,
            2,
            0,
            TimeUnit.MILLISECONDS,
            new java.util.concurrent.ArrayBlockingQueue<>(100),
            Thread.ofPlatform().daemon().name("quiz-sdk-callback-", 0).factory(),
            new ThreadPoolExecutor.AbortPolicy());
    monitor =
        java.util.concurrent.Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon().name("quiz-sdk-monitor").factory());
    monitor.scheduleWithFixedDelay(
        () -> {
          if (!fence.isRunning()) {
            stop();
            return;
          }
          try {
            var recoverable = service.recoverable();
            synchronized (this) {
              var retained =
                  recoverable.stream()
                      .map(ActivationService.State::id)
                      .collect(java.util.stream.Collectors.toSet());
              for (UUID id : java.util.List.copyOf(entries.keySet()))
                if (!retained.contains(id)) closeEntry(id);
            }
            for (var state : recoverable) {
              ensureStarted(state);
              synchronized (this) {
                var entry = entries.get(state.id());
                if (entry != null && entry.retryNeeded) {
                  entry.retryNeeded = false;
                  terminal(entry);
                }
              }
              requestReconcile(state.id());
            }
          } catch (RuntimeException unavailable) { /* Retry bounded persisted recovery on the next tick, no secret diagnostics. */ }
        },
        0,
        1000,
        TimeUnit.MILLISECONDS);
  }

  public synchronized CompletableFuture<Void> ensureStarted(ActivationService.State state) {
    if (!running || !fence.isRunning() || "STOPPED".equals(state.status()))
      return CompletableFuture.failedFuture(unavailable());
    var existing = entries.get(state.id());
    if (existing != null && existing.state.generation() == state.generation())
      return existing.ready;
    closeEntry(state.id());
    if (entries.size() >= ActivationService.MAX_ACTIVE_ACTIVATIONS) {
      service.recoveryFailed(state.id(), state.generation(), "ACTIVATION_CAPACITY");
      return CompletableFuture.failedFuture(unavailable());
    }
    var entry = new Entry(state);
    entries.put(state.id(), entry);
    connect(entry);
    return entry.ready;
  }

  private void connect(Entry entry) {
    count("connecting");
    try {
      entry.source =
          open.apply(
              entry.state,
              new EventListener() {
                @Override
                public void onConnected() {
                  enqueue(
                      () -> {
                        if (current(entry)
                            && service.connected(entry.state.id(), entry.state.generation())) {
                          count("connected");
                          entry.ready.complete(null);
                          requestReconcile(entry.state.id());
                        }
                      },
                      entry);
                }

                @Override
                public void onDisconnected(StreamFailure failure) {
                  enqueue(
                      () -> {
                        if (current(entry))
                          service.disconnected(entry.state.id(), entry.state.generation());
                      },
                      entry);
                }

                @Override
                public void onFailed(StreamFailure failure) {
                  terminal(entry);
                }

                @Override
                public void onEvent(CallEvent event) {
                  if (entry.state.callId().equals(event.callId()))
                    requestReconcile(entry.state.id());
                }
              });
      entry.source.completion().whenComplete((end, failure) -> terminal(entry));
    } catch (RuntimeException unavailable) {
      if (unavailable instanceof ActivationCredentialStore.Unavailable)
        entry.failureCode = "CREDENTIAL_UNAVAILABLE";
      terminal(entry);
    }
  }

  private void terminal(Entry entry) {
    enqueue(
        () -> {
          synchronized (this) {
            if (!current(entry)) return;
            try {
              service.recoveryFailed(
                  entry.state.id(),
                  entry.state.generation(),
                  entry.failures >= 5 ? "RETRY_EXHAUSTED" : entry.failureCode);
            } catch (RuntimeException databaseUnavailable) {/* Keep bounded retry/close work alive through a DB outage. */}
            entry.ready.completeExceptionally(unavailable());
            if (entry.source != null) {
              var old = entry.source;
              entry.source = null;
              old.close();
            }
            count("failed");
            if (++entry.failures > 5) {
              count("exhausted");
              return;
            }
            count("retry");
                // Replace entry so late callbacks from the old attempt cannot update the new attempt.
                var replacement = new Entry(entry.state);
            replacement.failures = entry.failures;
            entries.put(entry.state.id(), replacement);
            monitor.schedule(
                () -> {
                  synchronized (this) {
                    if (current(replacement)) connect(replacement);
                  }
                },
                Math.min(30, 1 << replacement.failures),
                TimeUnit.SECONDS);
          }
        },
        entry);
  }

  public void requestReconcile(UUID activation) {
    if (!running || !fence.isRunning() || !dirty.add(activation)) return;
    try {
      callbacks.execute(
          () -> {
            try {
              if (running && fence.isRunning()) reconcile.accept(activation);
            } catch (RuntimeException unavailable) { /* Next periodic observation retries; no optimistic roster. */ } finally {
              dirty.remove(activation);
            }
          });
    } catch (java.util.concurrent.RejectedExecutionException full) {
      dirty.remove(activation);
    }
  }

  private void enqueue(Runnable callback, Entry entry) {
    if (!running) return;
    try {
      callbacks.execute(
          () -> {
            try {
              if (current(entry)) callback.run();
            } catch (RuntimeException failure) {
              entry.retryNeeded = true;
              entry.ready.completeExceptionally(unavailable());
            }
          });
    } catch (java.util.concurrent.RejectedExecutionException full) {
      entry.retryNeeded = true;
      entry.ready.completeExceptionally(unavailable());
    }
  }

  private synchronized boolean current(Entry entry) {
    return running && fence.isRunning() && entries.get(entry.state.id()) == entry;
  }

  public synchronized void closeEntry(UUID id) {
    var entry = entries.remove(id);
    if (entry != null) {
      entry.ready.completeExceptionally(unavailable());
      if (entry.source != null) entry.source.close();
    }
  }

  @Override
  public synchronized void stop() {
    running = false;
    if (monitor != null) monitor.shutdownNow();
    for (UUID id : java.util.List.copyOf(entries.keySet())) closeEntry(id);
    if (callbacks != null) callbacks.shutdownNow();
    dirty.clear();
  }

  @Override
  public boolean isRunning() {
    return running;
  }

  @Override
  public void close() {
    stop();
  }

  private static IllegalStateException unavailable() {
    return new IllegalStateException("Activation subscription unavailable");
  }
}
