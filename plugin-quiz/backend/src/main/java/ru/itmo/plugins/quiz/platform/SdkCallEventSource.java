package ru.itmo.plugins.quiz.platform;

import java.util.UUID;
import pluginsdk.EventFilter;
import pluginsdk.EventListener;
import pluginsdk.PluginClient;
import pluginsdk.Subscription;
import ru.itmo.plugins.quiz.configuration.QuizProperties;

/** Production always uses the real SDK's TLS transport and JVM truststore. */
public final class SdkCallEventSource implements AutoCloseable {
  private static final EventFilter FILTER =
      EventFilter.of(
          "participant.joined",
          "participant.left",
          "participant.connection_aborted",
          "participant.reconnecting",
          "participant.reconnected",
          "participant.kicked",
          "call.ended");
  private final PluginClient client;
  private final Subscription subscription;

  public SdkCallEventSource(
      QuizProperties.StreamApi settings,
      UUID activation,
      String secret,
      String callId,
      EventListener listener) {
    var builder = PluginClient.builder(settings.target()).activation(activation, secret);
    settings.metadata().forEach(builder::metadata);
    client = builder.build();
    try {
      subscription = client.subscribeEvents(callId, FILTER, listener);
    } catch (RuntimeException exception) {
      client.close();
      throw new IllegalStateException("SDK subscription unavailable");
    }
  }
    // Test transport injection still uses the real SDK, not a replacement gRPC implementation.
    SdkCallEventSource(PluginClient client, String callId, EventListener listener) {
    this.client = client;
    subscription = client.subscribeEvents(callId, FILTER, listener);
  }

  public java.util.concurrent.CompletionStage<pluginsdk.SubscriptionEnd> completion() {
    return subscription.completion();
  }

  @Override
  public void close() {
    try {
      subscription.close();
    } finally {
      client.close();
    }
  }
}
