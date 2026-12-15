package ru.itmo.plugins.quiz;

import static org.assertj.core.api.Assertions.*;

import io.grpc.stub.StreamObserver;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import pluginsdk.CallEvent;
import pluginsdk.EventFilter;
import pluginsdk.PluginClient;
import pluginsdk.internal.proto.EventServiceGrpc;
import pluginsdk.internal.proto.SubscribeEventsRequest;
import pluginsdk.internal.proto.SubscribeEventsResponse;

class PlatformSdkTest {
  @Test
  void subscriptionUsesRealSdkSerializationFilterAndCallback() throws Exception {
    var receivedRequest = new CompletableFuture<SubscribeEventsRequest>();
    var receivedEvent = new CompletableFuture<CallEvent>();
    var service =
        new EventServiceGrpc.EventServiceImplBase() {
          @Override
          public void subscribe(
              SubscribeEventsRequest request, StreamObserver<SubscribeEventsResponse> observer) {
            receivedRequest.complete(request);
            observer.onNext(
                SubscribeEventsResponse.newBuilder()
                    .setEventId("test-event")
                    .setType("call.ended")
                    .setCallId("RM_test")
                    .build());
          }
        };
    var server = io.grpc.ServerBuilder.forPort(0).addService(service).build().start();
    UUID activation = UUID.randomUUID();
    try (var client =
            PluginClient.builder("localhost:" + server.getPort())
                .plaintext()
                .activation(activation, "test-only-secret")
                .build();
        var subscription =
            client.subscribeEvents(
                "RM_test", EventFilter.of("call.ended"), receivedEvent::complete)) {
      assertThat(receivedRequest.get(4, TimeUnit.SECONDS).getActivationId())
          .isEqualTo(activation.toString());
      assertThat(receivedRequest.get().getEventTypesList()).containsExactly("call.ended");
      assertThat(receivedRequest.get().getCallId()).isEqualTo("RM_test");
      assertThat(receivedEvent.get(4, TimeUnit.SECONDS).type()).isEqualTo("call.ended");
    } finally {
      server.shutdownNow().awaitTermination(4, TimeUnit.SECONDS);
    }
  }

  @Test
  void realSdkLoadsWithTheResolvedGrpcProtobufAndTlsTransportOnJava25() {
    assertThat(Runtime.version().feature()).isEqualTo(25);
    assertThat(EventFilter.of("call.ended").eventTypes()).containsExactly("call.ended");
    try (var client =
        PluginClient.builder("localhost:443")
            .activation(UUID.randomUUID(), "test-only-not-a-real-activation-secret")
            .build()) {
      assertThat(client).isNotNull();
    }
  }
}
