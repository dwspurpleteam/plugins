package ru.itmo.plugins.quiz.platform;

import static org.junit.jupiter.api.Assertions.*;
import io.grpc.stub.StreamObserver;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import pluginsdk.CallEvent;
import pluginsdk.PluginClient;
import pluginsdk.internal.proto.EventServiceGrpc;
import pluginsdk.internal.proto.SubscribeEventsRequest;
import pluginsdk.internal.proto.SubscribeEventsResponse;

class SdkCallEventSourceTest {
  @Test
  void usesRealSdkActivationFilterAndClosesTheStream() throws Exception {
    var received = new CompletableFuture<SubscribeEventsRequest>();
    var event = new CompletableFuture<CallEvent>();
    var server =
        io.grpc.ServerBuilder.forPort(0)
            .addService(
                new EventServiceGrpc.EventServiceImplBase() {
                  @Override
                  public void subscribe(
                      SubscribeEventsRequest request,
                      StreamObserver<SubscribeEventsResponse> observer) {
                    received.complete(request);
                    observer.onNext(
                        SubscribeEventsResponse.newBuilder()
                            .setEventId("event")
                            .setType("call.ended")
                            .setCallId("call")
                            .build());
                  }
                })
            .build()
            .start();
    UUID id = UUID.randomUUID();
    try (var client =
            PluginClient.builder("localhost:" + server.getPort())
                .plaintext()
                .activation(id, "test-secret")
                .build();
        var source = new SdkCallEventSource(client, "call", event::complete)) {
      assertEquals(id.toString(), received.get(3, TimeUnit.SECONDS).getActivationId());
      assertEquals(7, received.get().getEventTypesCount());
      assertEquals("call.ended", event.get(3, TimeUnit.SECONDS).type());
      source.close();
      assertEquals(
          pluginsdk.SubscriptionEnd.CLOSED,
          source.completion().toCompletableFuture().get(3, TimeUnit.SECONDS));
    } finally {
      server.shutdownNow().awaitTermination(3, TimeUnit.SECONDS);
    }
  }
}
