package ru.itmo.plugins.quiz.platform;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import ru.itmo.plugins.quiz.configuration.ControlProperties;
import ru.itmo.plugins.quiz.runtime.SingletonFence;

class ControlSecurityTest {
  @Test
  void privateListenerRejectsForeignSourceRegardlessOfForwardedHeadersAndClosesOnStop()
      throws Exception {
    assertThrows(
        IllegalArgumentException.class,
        () -> new ControlProperties(true, "0.0.0.0", 8082, "127.0.0.1", "127.0.0.3"));
    assertThrows(
        IllegalArgumentException.class,
        () -> new ControlProperties(true, "127.0.0.1", 8082, null, null));
    var fence = mock(SingletonFence.class);
    when(fence.isRunning()).thenReturn(true);
    var controller = mock(ControlController.class);
    int port;
    try (var socket = new java.net.ServerSocket(0)) {
      port = socket.getLocalPort();
    }
    var denied =
        new ControlServer(
            new ControlProperties(true, "127.0.0.1", port, "127.0.0.2", "127.0.0.3"), controller, fence);
    denied.start();
    try (var http = HttpClient.newHttpClient()) {
      var response =
          http.send(
              HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/control"))
                  .header("X-Control-Source", "127.0.0.3")
                  .POST(HttpRequest.BodyPublishers.ofString("secret"))
                  .build(),
              HttpResponse.BodyHandlers.ofString());
      assertEquals(403, response.statusCode());
      assertFalse(response.body().contains("secret"));
      verifyNoInteractions(controller);
    } finally {
      denied.stop();
    }
    assertFalse(denied.isRunning());
    var allowed =
        new ControlServer(
            new ControlProperties(true, "127.0.0.1", port, "127.0.0.1", "127.0.0.3"), controller, fence);
    when(controller.handle(anyMap()))
        .thenReturn(new ControlController.Reply(UUID.randomUUID(), "call", "STOPPED"));
    allowed.start();
    try (var http = HttpClient.newHttpClient()) {
      var endpoint = URI.create("http://127.0.0.1:" + port + "/control");
      for (String source : List.of("127.0.0.2", "localhost", "127.0.0.3, 127.0.0.1")) {
        var forged = HttpRequest.newBuilder(endpoint)
            .header("X-Control-Source", source)
            .POST(HttpRequest.BodyPublishers.noBody())
            .build();
        assertEquals(403, http.send(forged, HttpResponse.BodyHandlers.discarding()).statusCode());
      }
      verifyNoInteractions(controller);

      var request =
          HttpRequest.newBuilder(endpoint)
              .header("X-Control-Source", "127.0.0.3")
              .POST(HttpRequest.BodyPublishers.ofString("{\"operation\":\"deactivate\"}"))
              .build();
      assertEquals(200, http.send(request, HttpResponse.BodyHandlers.ofString()).statusCode());
      when(fence.isRunning()).thenReturn(false);
      assertEquals(503, http.send(request, HttpResponse.BodyHandlers.ofString()).statusCode());
      verify(controller, times(1)).handle(anyMap());
    } finally {
      allowed.stop();
    }
  }

  @Test
  void controllerAcceptsExactLegacyStopAndDoesNotAcknowledgeFailedSdkStartup() {
    var service = mock(ActivationService.class);
    var registry = mock(ActivationSubscriptionRegistry.class);
    var controller = new ControlController(service, registry);
    UUID id = UUID.randomUUID();
    var start =
        Map.<String, Object>of(
            "schemaVersion",
            "1.0",
            "activationId",
            id.toString(),
            "callId",
            "call",
            "pluginId",
            "quiz",
            "activationSecret",
            "secret",
            "pluginVersion",
            "1",
            "registryId",
            "local",
            "initialContext",
            Map.of());
    var state = new ActivationService.State(id, "call", "STARTING", 1);
    when(service.prepare(eq(id), eq("call"), eq("1"), eq("local"), eq("secret"), anyMap()))
        .thenReturn(state);
    when(registry.ensureStarted(state))
        .thenReturn(
            java.util.concurrent.CompletableFuture.failedFuture(
                new IllegalStateException("secret must not propagate")));
    assertEquals(
        "SDK startup unavailable",
        assertThrows(IllegalStateException.class, () -> controller.handle(start)).getMessage());
    var optional = new java.util.HashMap<>(start);
    optional.remove("initialContext");
    assertEquals(
        "SDK startup unavailable",
        assertThrows(IllegalStateException.class, () -> controller.handle(optional)).getMessage());
    optional.put("initialContext", null);
    assertEquals(
        "SDK startup unavailable",
        assertThrows(IllegalStateException.class, () -> controller.handle(optional)).getMessage());
    verify(service, times(3)).prepare(id, "call", "1", "local", "secret", Map.of());
    optional.put("initialContext", List.of());
    assertThrows(ActivationService.Conflict.class, () -> controller.handle(optional));
    var stop =
        Map.<String, Object>of(
            "schemaVersion",
            "1.0",
            "operation",
            "deactivate",
            "activationId",
            id.toString(),
            "callId",
            "call",
            "pluginId",
            "quiz",
            "requestedBy",
            "moderator",
            "activationSecret",
            "secret");
    when(service.stop(id, "call", "secret"))
        .thenReturn(new ActivationService.State(id, "call", "STOPPED", 2));
    assertEquals("STOPPED", controller.handle(stop).status());
    var order = inOrder(service, registry);
    order.verify(service).stop(id, "call", "secret");
    order.verify(registry).closeEntry(id);
    assertThrows(
        ActivationService.Conflict.class,
        () -> controller.handle(Map.of("activationSecret", "secret")));
  }
}
