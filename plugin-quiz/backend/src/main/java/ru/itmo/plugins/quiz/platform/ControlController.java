package ru.itmo.plugins.quiz.platform;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/** Invoked exclusively by the dedicated private listener, never registered on the public servlet. */
public final class ControlController {
  public record Reply(UUID activationId, String callId, String status) {}

  private final ActivationService activations;
  private final ActivationSubscriptionRegistry subscriptions;

  public ControlController(
      ActivationService activations, ActivationSubscriptionRegistry subscriptions) {
    this.activations = activations;
    this.subscriptions = subscriptions;
  }

  public Reply handle(Map<String, Object> input) {
    if (input == null) throw new ActivationService.Conflict("INVALID_CONTROL");
    if (!"1.0".equals(input.get("schemaVersion")) || !"quiz".equals(input.get("pluginId")))
      throw new ActivationService.Conflict("INVALID_CONTROL");
    boolean stop = "deactivate".equals(input.get("operation"));
    Set<String> required =
        stop
            ? Set.of(
                "schemaVersion",
                "operation",
                "activationId",
                "callId",
                "pluginId",
                "requestedBy",
                "activationSecret")
            : Set.of(
                "schemaVersion",
                "activationId",
                "callId",
                "pluginId",
                "activationSecret",
                "pluginVersion",
                "registryId");
    var allowed = new java.util.HashSet<>(required);
    if (!stop) {
      allowed.add("operation");
      allowed.add("initialContext");
    }
    if (!input.keySet().containsAll(required)
        || !allowed.containsAll(input.keySet())
        || (!stop && input.containsKey("operation") && !"activate".equals(input.get("operation"))))
      throw new ActivationService.Conflict("INVALID_CONTROL");
    UUID id;
    try {
      String raw = string(input, "activationId", 36);
      id = UUID.fromString(raw);
      if (!id.toString().equalsIgnoreCase(raw)) throw new IllegalArgumentException();
    } catch (IllegalArgumentException invalid) {
      throw new ActivationService.Conflict("INVALID_CONTROL");
    }
    String call = string(input, "callId", 256), secret = string(input, "activationSecret", 4096);
    if (stop) {
      string(input, "requestedBy", 256);
      var state = activations.stop(id, call, secret);
      subscriptions.closeEntry(id);
      return new Reply(id, call, state.status());
    }
        // Existing Manager defaults this optional seed to null. It never supplies browser authority.
        var context = input.get("initialContext");
    if (context != null && !(context instanceof Map<?, ?>))
      throw new ActivationService.Conflict("INVALID_CONTROL");
    @SuppressWarnings("unchecked")
    Map<String, Object> initial = context == null ? Map.of() : (Map<String, Object>) context;
    var state =
        activations.prepare(
            id,
            call,
            string(input, "pluginVersion", 256),
            string(input, "registryId", 256),
            secret,
            initial);
    try {
      subscriptions.ensureStarted(state).get(4, TimeUnit.SECONDS);
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException("SDK startup unavailable");
    } catch (Exception unavailable) {
      throw new IllegalStateException("SDK startup unavailable");
    }
        // A stop committed during startup must win even if an earlier connected callback completed the future.
        if (activations.recoverable().stream()
        .noneMatch(
            current ->
                current.id().equals(id)
                    && current.generation() == state.generation()
                    && "ACTIVE".equals(current.status())))
      throw new ActivationService.Conflict("ACTIVATION_STOPPED");
    return new Reply(id, call, "ACTIVE");
  }

  private static String string(Map<String, Object> input, String key, int limit) {
    if (!(input.get(key) instanceof String value)
        || value.isEmpty()
        || value.codePointCount(0, value.length()) > limit) {
      throw new ActivationService.Conflict("INVALID_CONTROL");
    }
    return value;
  }
}
