package ru.itmo.plugins.quiz.platform;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.util.Map;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.springframework.context.SmartLifecycle;
import ru.itmo.plugins.quiz.configuration.ControlProperties;
import ru.itmo.plugins.quiz.runtime.SingletonFence;
import tools.jackson.databind.json.JsonMapper;

/** Private HTTP listener for commands forwarded by the shared ingress. Disabled until provisioned. */
public final class ControlServer implements SmartLifecycle {
  private final ControlProperties settings;
  private final ControlController controller;
  private final SingletonFence fence;
  private HttpServer server;
  private ThreadPoolExecutor workers;
  private final JsonMapper json = JsonMapper.builder().build();

  public ControlServer(
      ControlProperties settings, ControlController controller, SingletonFence fence) {
    this.settings = settings;
    this.controller = controller;
    this.fence = fence;
  }

  private boolean fromManager(HttpExchange exchange) {
    var peer = exchange.getRemoteAddress().getAddress();
    if (!peer.equals(ControlProperties.privateAddress(settings.ingress()))) {
      return false;
    }

    // Only the ingress supplies this header. Never resolve a name from a request.
    var sources = exchange.getRequestHeaders().get("X-Control-Source");
    return sources != null
        && sources.size() == 1
        && ControlProperties.privateAddress(settings.manager())
            .getHostAddress()
            .equals(sources.getFirst());
  }

  @Override
  public synchronized void start() {
    if (!settings.enabled() || server != null) return;
    try {
      server =
          HttpServer.create(
              new InetSocketAddress(
                  ControlProperties.privateAddress(settings.bindAddress()), settings.port()),
              32);
      workers =
          new ThreadPoolExecutor(
              4,
              4,
              0,
              TimeUnit.MILLISECONDS,
              new java.util.concurrent.ArrayBlockingQueue<>(32),
              Thread.ofPlatform().daemon().name("quiz-control-", 0).factory(),
              new ThreadPoolExecutor.AbortPolicy());
      server.setExecutor(workers);
      server.createContext(
          "/control",
          exchange -> {
            byte[] response;
            int status;
            try {
              exchange.getResponseHeaders().set("Cache-Control", "no-store");
              exchange.getResponseHeaders().set("Content-Type", "application/json");
              if (!fromManager(exchange)) {
                status = 403;
                response = json.writeValueAsBytes(Map.of("code", "CONTROL_SOURCE_DENIED"));
              } else if (!fence.isRunning()) {
                status = 503;
                response = json.writeValueAsBytes(Map.of("code", "RUNTIME_UNAVAILABLE"));
              } else if (!"POST".equals(exchange.getRequestMethod())
                  || !"/control".equals(exchange.getRequestURI().getRawPath())
                  || exchange.getRequestURI().getRawQuery() != null) {
                status = 404;
                response = json.writeValueAsBytes(Map.of("code", "NOT_FOUND"));
              } else {
                byte[] body = exchange.getRequestBody().readNBytes(16 * 1024 * 1024 + 1);
                if (body.length > 16 * 1024 * 1024) {
                  status = 413;
                  response = json.writeValueAsBytes(Map.of("code", "PAYLOAD_TOO_LARGE"));
                } else {
                  Map<String, Object> input;
                  try {
                    input =
                        json.readValue(
                            body,
                            new tools.jackson.core.type.TypeReference<Map<String, Object>>() {});
                  } catch (Exception invalid) {
                    throw new ActivationService.Conflict("INVALID_CONTROL");
                  }
                  if (!fence.isRunning())
                    throw new IllegalStateException("Runtime fence unavailable");
                  var reply = controller.handle(input);
                  if (!fence.isRunning())
                    throw new IllegalStateException("Runtime fence unavailable");
                  response = json.writeValueAsBytes(reply);
                  status = 200;
                }
              }
            } catch (ActivationService.Conflict conflict) {
              status = "INVALID_CONTROL".equals(conflict.getMessage()) ? 422 : 409;
              response = json.writeValueAsBytes(Map.of("code", conflict.getMessage()));
            } catch (Exception unavailable) {
              status = 503;
              response = json.writeValueAsBytes(Map.of("code", "CONTROL_UNAVAILABLE"));
            }
            try {
              exchange.sendResponseHeaders(status, response.length);
              exchange.getResponseBody().write(response);
            } finally {
              exchange.close();
            }
          });
      server.start();
    } catch (Exception failure) {
      stop();
      throw new IllegalStateException("Cannot start private control listener");
    }
  }

  @Override
  public synchronized void stop() {
    if (server != null) {
      server.stop(1);
      server = null;
    }
    if (workers != null) workers.shutdownNow();
  }

  @Override
  public synchronized boolean isRunning() {
    return server != null;
  }

  @Override
  public int getPhase() {
    return 100;
  }
}
