package ru.itmo.plugins.quiz.configuration;

import static org.assertj.core.api.Assertions.*;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

class QuizPropertiesTest {
  @TempDir Path temp;

  @Configuration(proxyBeanMethods = false)
  @EnableConfigurationProperties(QuizProperties.class)
  static class Config {}

  @Test
  void missingTrustConfigurationFailsBinding() {
    new ApplicationContextRunner()
        .withUserConfiguration(Config.class)
        .withPropertyValues("quiz.host.base-url=https://meet.invalid")
        .run(context -> assertThat(context).hasFailed());
  }

  @Test
  void onlyTheInternalMeetEndpointMayUseHttp() {
    var timeout = Duration.ofSeconds(1);
    var api = URI.create("https://calls.vareonix.cc/apps/plugin-quiz/api/v1");
    var meet = URI.create("http://meet:6080/meet");

    assertThat(new QuizProperties.Host(meet, temp, timeout, timeout, api).baseUrl()).isEqualTo(meet);
    for (String url : java.util.List.of(
        "http://meet:6081/meet", "http://meet:6080/other", "http://meet.example:6080/meet")) {
      assertThatThrownBy(() -> new QuizProperties.Host(URI.create(url), temp, timeout, timeout, api))
          .isInstanceOf(IllegalArgumentException.class);
    }

    assertThatThrownBy(() -> new QuizProperties.Host(meet, temp, timeout, timeout, meet))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void invalidHostAndMetadataCannotWeakenTrust() {
    assertThatThrownBy(
            () ->
                new QuizProperties.Host(
                    URI.create("http://meet.invalid"),
                    temp,
                    Duration.ofSeconds(1),
                    Duration.ofSeconds(2),
                    URI.create("https://calls.vareonix.cc/apps/plugin-quiz/api/v1")))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () ->
                new QuizProperties.Host(
                    URI.create("https://user:password@meet.invalid"),
                    temp,
                    Duration.ofSeconds(1),
                    Duration.ofSeconds(2),
                    URI.create("https://calls.vareonix.cc/apps/plugin-quiz/api/v1")))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () ->
                new QuizProperties.StreamApi(
                    "stream:443", null, Map.of("authorization", "override"), Duration.ofSeconds(4)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () ->
                new QuizProperties.StreamApi("stream:65536", null, Map.of(), Duration.ofSeconds(4)))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void validatesRealSecretFilesWithoutEchoingTheirContents() throws Exception {
    Path service = temp.resolve("service");
    Path key = temp.resolve("key");
    Files.writeString(service, "test-only-service-key-with-at-least-32-characters");
    Files.writeString(key, Base64.getEncoder().encodeToString(new byte[32]));
    var properties = properties(service, key);
    assertThatCode(() -> new SecretFiles(properties)).doesNotThrowAnyException();
    Files.writeString(key, "SENSITIVE-INVALID-KEY");
    assertThatThrownBy(() -> new SecretFiles(properties))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("Encryption key must be a base64 encoded AES-256 key")
        .hasNoCause();
    assertThat(properties.toString()).doesNotContain("SENSITIVE-INVALID-KEY");
  }

  @Test
  void missingOrOversizedSecretsFailClosed() throws Exception {
    assertThatThrownBy(() -> new SecretFiles(properties(temp.resolve("absent"), temp)))
        .hasMessage("Cannot read integration secret file");
    Path service = temp.resolve("oversized");
    Files.writeString(service, "x".repeat(4097));
    assertThatThrownBy(() -> new SecretFiles(properties(service, temp)))
        .hasMessage("Cannot read integration secret file");
  }

  private QuizProperties properties(Path service, Path key) {
    return new QuizProperties(
        new QuizProperties.Host(
            URI.create("https://meet.invalid"),
            service,
            Duration.ofSeconds(1),
            Duration.ofSeconds(2),
            URI.create("https://calls.vareonix.cc/apps/plugin-quiz/api/v1")),
        new QuizProperties.StreamApi("stream.invalid:443", null, Map.of(), Duration.ofSeconds(4)),
        new QuizProperties.Encryption("primary", Map.of("primary", key)));
  }
}
