package ru.itmo.plugins.quiz.platform;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import pluginsdk.EventListener;
import ru.itmo.plugins.quiz.runtime.SingletonFence;

class ActivationSubscriptionRegistryTest {
  @Test
  void deduplicatesSubscriptionsRejectsLateCallbacksAndClosesOnFenceLoss() throws Exception {
    var service = mock(ActivationService.class);
    var fence = mock(SingletonFence.class);
    when(fence.isRunning()).thenReturn(true);
    var source = mock(SdkCallEventSource.class);
    when(source.completion()).thenReturn(new CompletableFuture<>());
    var listener = new AtomicReference<EventListener>();
    var opened = new java.util.concurrent.atomic.AtomicInteger();
    var state = new ActivationService.State(UUID.randomUUID(), "call", "STARTING", 1);
    when(service.connected(state.id(), 1)).thenReturn(true);
    when(service.recoverable()).thenReturn(List.of(state));
    try (var registry =
        new ActivationSubscriptionRegistry(
            service,
            fence,
            id -> {},
            (current, events) -> {
              opened.incrementAndGet();
              listener.set(events);
              return source;
            })) {
      registry.start();
      var ready = registry.ensureStarted(state);
      assertSame(ready, registry.ensureStarted(state));
      assertEquals(1, opened.get());
      listener.get().onConnected();
      ready.get(3, TimeUnit.SECONDS);
      verify(service).connected(state.id(), 1);
      when(service.recoverable()).thenReturn(List.of());
      registry.closeEntry(state.id());
      verify(source).close();
      listener.get().onConnected();
      Thread.sleep(100);
      verify(service, times(1)).connected(state.id(), 1);
      when(fence.isRunning()).thenReturn(false);
      org.awaitility.Awaitility.await()
          .atMost(java.time.Duration.ofSeconds(3))
          .until(() -> !registry.isRunning());
      assertTrue(registry.ensureStarted(state).isCompletedExceptionally());
    }
  }

  @Test
  void databaseCallbackFailureClosesOldStreamAndRecoversWithoutDuplicateSubscription()
      throws Exception {
    var service = mock(ActivationService.class);
    var fence = mock(SingletonFence.class);
    when(fence.isRunning()).thenReturn(true);
    var state = new ActivationService.State(UUID.randomUUID(), "call", "STARTING", 1);
    when(service.recoverable()).thenReturn(List.of(state));
    when(service.connected(state.id(), 1))
        .thenThrow(
            new org.springframework.dao.DataAccessResourceFailureException("fixture DB outage"))
        .thenReturn(true);
    doThrow(new org.springframework.dao.DataAccessResourceFailureException("fixture DB outage"))
        .doNothing()
        .when(service)
        .recoveryFailed(eq(state.id()), eq(1L), anyString());
    var listeners = new java.util.concurrent.CopyOnWriteArrayList<EventListener>();
    var streams = new java.util.concurrent.CopyOnWriteArrayList<SdkCallEventSource>();
    try (var registry =
        new ActivationSubscriptionRegistry(
            service,
            fence,
            id -> {},
            (current, listener) -> {
              var stream = mock(SdkCallEventSource.class);
              when(stream.completion()).thenReturn(new CompletableFuture<>());
              listeners.add(listener);
              streams.add(stream);
              return stream;
            })) {
      registry.start();
      registry.ensureStarted(state);
      listeners.getFirst().onConnected();
      org.awaitility.Awaitility.await()
          .atMost(java.time.Duration.ofSeconds(7))
          .until(() -> listeners.size() == 2);
      verify(streams.getFirst()).close();
      listeners.get(1).onConnected();
      registry.ensureStarted(state).get(3, TimeUnit.SECONDS);
      assertEquals(2, streams.size());
      verify(service, times(2)).connected(state.id(), 1);
    }
    verify(streams.get(1)).close();
  }
}
