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
    @Test void deduplicatesSubscriptionsRejectsLateCallbacksAndClosesOnFenceLoss() throws Exception {
        var service = mock(ActivationService.class); var fence = mock(SingletonFence.class);
        when(fence.isRunning()).thenReturn(true);
        var source = mock(SdkCallEventSource.class);
        when(source.completion()).thenReturn(new CompletableFuture<>());
        var listener = new AtomicReference<EventListener>();
        var opened = new java.util.concurrent.atomic.AtomicInteger();
        var state = new ActivationService.State(UUID.randomUUID(), "call", "STARTING", 1);
        when(service.connected(state.id(), 1)).thenReturn(true);
        when(service.recoverable()).thenReturn(List.of(state));
        try (var registry = new ActivationSubscriptionRegistry(service, fence, id -> {}, (current, events) -> {
            opened.incrementAndGet(); listener.set(events); return source;
        })) {
            registry.start();
            var ready = registry.ensureStarted(state);
            assertSame(ready, registry.ensureStarted(state)); assertEquals(1, opened.get());
            listener.get().onConnected(); ready.get(3, TimeUnit.SECONDS);
            verify(service).connected(state.id(), 1);
            when(service.recoverable()).thenReturn(List.of());
            registry.closeEntry(state.id()); verify(source).close();
            listener.get().onConnected(); Thread.sleep(100);
            verify(service, times(1)).connected(state.id(), 1);
            when(fence.isRunning()).thenReturn(false);
            org.awaitility.Awaitility.await().atMost(java.time.Duration.ofSeconds(3)).until(() -> !registry.isRunning());
            assertTrue(registry.ensureStarted(state).isCompletedExceptionally());
        }
    }
}
