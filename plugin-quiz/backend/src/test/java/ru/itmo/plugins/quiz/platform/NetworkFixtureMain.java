package ru.itmo.plugins.quiz.platform;

import java.net.InetAddress;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import com.sun.net.httpserver.HttpServer;
import io.grpc.stub.StreamObserver;
import pluginsdk.internal.proto.*;
import tools.jackson.databind.json.JsonMapper;

/** Test-only TLS SDK/Meet peer for packaged-runtime/network/restart exercises. Never shipped in bootJar. */
public final class NetworkFixtureMain {
  public static void main(String[] args) throws Exception {
    var json = JsonMapper.builder().build();
    var context = Path.of(args[2]);
    var version = new AtomicLong(System.currentTimeMillis());
    var sdkConnections = new AtomicLong();
    var grpc =
        io.grpc.netty.shaded.io.grpc.netty.NettyServerBuilder.forPort(443)
            .useTransportSecurity(Path.of(args[0]).toFile(), Path.of(args[1]).toFile())
            .addService(
                io.grpc.ServerInterceptors.intercept(
                    new EventServiceGrpc.EventServiceImplBase() {
                      @Override
                      public void subscribe(
                          SubscribeEventsRequest request,
                          StreamObserver<SubscribeEventsResponse> observer) {
                        try {
                          var settings = json.readTree(Files.readString(context));
                          if (!settings
                                  .path("activationId")
                                  .asString()
                                  .equals(request.getActivationId())
                              || request.getEventTypesCount() != 7) {
                            observer.onError(io.grpc.Status.PERMISSION_DENIED.asRuntimeException());
                            return;
                          }
                        } catch (Exception invalid) {
                          observer.onError(io.grpc.Status.UNAVAILABLE.asRuntimeException());
                          return;
                        }
                        sdkConnections.incrementAndGet();
                        observer.onNext(
                            SubscribeEventsResponse.newBuilder()
                                .setEventId(UUID.randomUUID().toString())
                                .setType("participant.joined")
                                .setCallId(request.getCallId())
                                .build());
                      }
                    },
                    new io.grpc.ServerInterceptor() {
                      @Override
                      public <ReqT, RespT> io.grpc.ServerCall.Listener<ReqT> interceptCall(
                          io.grpc.ServerCall<ReqT, RespT> call,
                          io.grpc.Metadata headers,
                          io.grpc.ServerCallHandler<ReqT, RespT> next) {
                        try {
                          var settings = json.readTree(Files.readString(context));
                          String expected =
                              "Bearer " + settings.path("activationSecret").asString();
                          if (expected.equals(
                              headers.get(
                                  io.grpc.Metadata.Key.of(
                                      "authorization", io.grpc.Metadata.ASCII_STRING_MARSHALLER))))
                            return next.startCall(call, headers);
                        } catch (Exception invalid) {/* Safe test-only denial. */}
                        call.close(io.grpc.Status.UNAUTHENTICATED, new io.grpc.Metadata());
                        return new io.grpc.ServerCall.Listener<ReqT>() {};
                      }
                    }))
            .build()
            .start();
    var http = HttpServer.create(new java.net.InetSocketAddress(6080), 16);
        // Registry HTTP fixture; Manager itself is an unmodified published application image.
        http.createContext(
        "/v1/plugins",
        exchange -> {
          byte[] response;
          int status = 200;
          String path = exchange.getRequestURI().getPath();
          if (path.equals("/v1/plugins/quiz/versions/1.0.0/manifest"))
            response = Files.readAllBytes(context.getParent().resolve("manifest.json"));
          else if (path.equals("/v1/plugins/quiz/versions"))
            response =
                json.writeValueAsBytes(
                    Map.of(
                        "items",
                        List.of(Map.of("version", "1.0.0")),
                        "page",
                        1,
                        "limit",
                        20,
                        "totalItems",
                        1,
                        "totalPages",
                        1));
          else {
            status = 404;
            response = "{}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
          }
          exchange.getResponseHeaders().set("Content-Type", "application/json");
          exchange.sendResponseHeaders(status, response.length);
          exchange.getResponseBody().write(response);
          exchange.close();
        });
    http.createContext(
        "/meet/internal-api/v1/plugin-services/",
        exchange -> {
          int status = 503;
          Object body = Map.of("code", "FIXTURE_UNAVAILABLE");
          try {
            var settings = json.readTree(Files.readString(context));
            String key = exchange.getRequestHeaders().getFirst("Authorization");
            var proxy = InetAddress.getByName("quiz-meet-service.vareonix.cc");

            if (!proxy.equals(exchange.getRemoteAddress().getAddress())) {
              status = 403;
            } else if (!("Bearer " + settings.path("serviceKey").asString()).equals(key)) {
              status = 401;
            } else if (exchange.getRequestURI().getPath().endsWith("/grants/verify")) {
              var input = json.readTree(exchange.getRequestBody().readNBytes(65536));
              var principal =
                  settings.path("principals").path(input.path("accessToken").asString());
              if (!principal.isMissingNode()
                  && exchange
                      .getRequestURI()
                      .getPath()
                      .contains(
                          "/activations/" + principal.path("activationId").asString() + "/")) {
                status = 200;
                body = principal;
              } else status = 401;
            } else if (exchange.getRequestURI().getPath().endsWith("/lifecycle")) {
              status = 200;
              var lifecycle = new HashMap<String, Object>();
              lifecycle.put("roomId", "room");
              lifecycle.put("runtimeCallId", "RM_network");
              lifecycle.put("schemaVersion", 2);
              lifecycle.put("pluginId", "quiz");
              lifecycle.put("activationId", settings.path("activationId").asString());
              lifecycle.put("state", "ACTIVE");
              lifecycle.put("observedAt", Instant.now().toString());
              lifecycle.put("endedAt", null);
              body = lifecycle;
            } else if (exchange.getRequestURI().getPath().endsWith("/roster")) {
              var members = new ArrayList<Map<String, Object>>();
              for (var principal : settings.path("principals")) {
                var member = new HashMap<String, Object>();
                for (String field :
                    List.of(
                        "subjectId", "session", "identity", "platformRole", "platformPermissions"))
                  member.put(field, principal.path(field));
                members.add(member);
              }
              status = 200;
              body =
                  Map.of(
                      "schemaVersion",
                      2,
                      "pluginId",
                      "quiz",
                      "activationId",
                      settings.path("activationId").asString(),
                      "roomId",
                      "room",
                      "runtimeCallId",
                      "RM_network",
                      "capturedAt",
                      Instant.now().toString(),
                      "observedAt",
                      Instant.now().toString(),
                      "version",
                      version.incrementAndGet(),
                      "members",
                      members);
            }
          } catch (Exception invalid) {
            status = 503;
          }
          byte[] response = json.writeValueAsBytes(body);
          exchange.getResponseHeaders().set("Content-Type", "application/json");
          exchange.sendResponseHeaders(status, response.length);
          exchange.getResponseBody().write(response);
          exchange.close();
        });
    http.createContext(
        "/test/metrics",
        exchange -> {
          byte[] response = json.writeValueAsBytes(Map.of("sdkConnections", sdkConnections.get()));
          exchange.sendResponseHeaders(200, response.length);
          exchange.getResponseBody().write(response);
          exchange.close();
        });
    http.start();
    Runtime.getRuntime()
        .addShutdownHook(
            new Thread(
                () -> {
                  http.stop(0);
                  grpc.shutdownNow();
                }));
    System.out.println("Network fixture ready");
    grpc.awaitTermination();
  }
}
