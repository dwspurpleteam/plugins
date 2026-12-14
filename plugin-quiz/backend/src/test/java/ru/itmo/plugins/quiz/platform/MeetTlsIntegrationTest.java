package ru.itmo.plugins.quiz.platform;

import static org.junit.jupiter.api.Assertions.*;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import ru.itmo.plugins.quiz.configuration.QuizProperties;
import tools.jackson.databind.json.JsonMapper;

class MeetTlsIntegrationTest {
  @TempDir Path temp;

  @Test
  void verifiesRealTlsCaHostnameAndScopedHttpContract() throws Exception {
    String executable =
        System.getProperty("os.name").startsWith("Windows") ? "keytool.exe" : "keytool";
    Path storePath = temp.resolve("tls.p12"), serviceKey = temp.resolve("service");
    var tool =
        new ProcessBuilder(
                Path.of(System.getProperty("java.home"), "bin", executable).toString(),
                "-genkeypair",
                "-alias",
                "server",
                "-keyalg",
                "RSA",
                "-storetype",
                "PKCS12",
                "-keystore",
                storePath.toString(),
                "-storepass",
                "test-password",
                "-keypass",
                "test-password",
                "-dname",
                "CN=localhost",
                "-ext",
                "SAN=dns:localhost",
                "-validity",
                "2",
                "-noprompt")
            .redirectErrorStream(true)
            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .start();
    assertTrue(tool.waitFor(30, java.util.concurrent.TimeUnit.SECONDS));
    assertEquals(0, tool.exitValue());
    var store = KeyStore.getInstance("PKCS12");
    try (var input = Files.newInputStream(storePath)) {
      store.load(input, "test-password".toCharArray());
    }
    var km = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
    km.init(store, "test-password".toCharArray());
    var trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
    trust.init(store);
    var serverTls = SSLContext.getInstance("TLS");
    serverTls.init(km.getKeyManagers(), null, null);
    var clientTls = SSLContext.getInstance("TLS");
    clientTls.init(null, trust.getTrustManagers(), null);
    var server = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.setHttpsConfigurator(new HttpsConfigurator(serverTls));
    UUID id = UUID.randomUUID();
    Files.writeString(serviceKey, "k".repeat(43));
    var calls = new java.util.concurrent.atomic.AtomicInteger();
    var validRequest = new java.util.concurrent.atomic.AtomicBoolean(true);
    server.createContext(
        "/internal-api/v1/plugin-services/activations/" + id + "/grants/verify",
        exchange -> {
          calls.incrementAndGet();
          String body =
              new String(
                  exchange.getRequestBody().readAllBytes(),
                  java.nio.charset.StandardCharsets.UTF_8);
          validRequest.compareAndSet(
              true,
              "POST".equals(exchange.getRequestMethod())
                  && ("Bearer " + "k".repeat(43))
                      .equals(exchange.getRequestHeaders().getFirst("Authorization"))
                  && body.contains("a".repeat(43))
                  && !body.contains("activationId"));
          byte[] response =
              JsonMapper.builder()
                  .build()
                  .writeValueAsBytes(
                      platform(
                          new LaunchPrincipal(
                              id,
                              "call",
                              "room",
                              "subject",
                              "quiz",
                              "participant",
                              "speaker",
                              List.of("quiz:read"),
                              Instant.now().plusSeconds(120),
                              true)));
          exchange.getResponseHeaders().set("Content-Type", "application/json");
          exchange.sendResponseHeaders(200, response.length);
          try (var output = exchange.getResponseBody()) {
            output.write(response);
          }
        });
    server.start();
    try {
      int port = server.getAddress().getPort();
      var host =
          new QuizProperties.Host(
              URI.create("https://localhost:" + port),
              serviceKey,
              Duration.ofSeconds(2),
              Duration.ofSeconds(4),
              URI.create("https://calls.vareonix.cc/apps/plugin-quiz/api/v1"));
      var registry = new SimpleMeterRegistry();
      try (var untrusted = new MeetContextClient(host, registry)) {
        assertEquals(
            503,
            assertThrows(
                    MeetContextClient.VerificationFailure.class,
                    () -> untrusted.verify("a".repeat(43), id))
                .status());
      }
      try (var http =
              HttpClient.newBuilder()
                  .sslContext(clientTls)
                  .connectTimeout(Duration.ofSeconds(2))
                  .build();
          var trusted = new MeetContextClient(host, registry, http)) {
        assertEquals(id, trusted.verify("a".repeat(43), id).activationId());
        trusted.verify("a".repeat(43), id);
      }
      var wrongHost =
          new QuizProperties.Host(
              URI.create("https://127.0.0.1:" + port),
              serviceKey,
              Duration.ofSeconds(2),
              Duration.ofSeconds(4),
              URI.create("https://calls.vareonix.cc/apps/plugin-quiz/api/v1"));
      try (var http = HttpClient.newBuilder().sslContext(clientTls).build();
          var client = new MeetContextClient(wrongHost, registry, http)) {
        assertEquals(
            503,
            assertThrows(
                    MeetContextClient.VerificationFailure.class,
                    () -> client.verify("a".repeat(43), id))
                .status());
      }
      assertEquals(2, calls.get());
      assertTrue(validRequest.get());
    } finally {
      server.stop(0);
    }
  }

  private static MeetContextClient.PlatformPrincipal platform(LaunchPrincipal p) {
    return new MeetContextClient.PlatformPrincipal(
        2,
        p.pluginId(),
        p.activationId(),
        p.roomId(),
        p.callId(),
        new MeetContextClient.Session(p.participantIdentity()),
        p.subjectId(),
        new MeetContextClient.Identity("account", true),
        p.role(),
        java.util.Map.of("meetingJoin", true),
        "https://calls.vareonix.cc/apps/plugin-quiz/api/v1",
        List.of("plugin.api"),
        p.expiresAt(),
        Instant.now());
  }
}
