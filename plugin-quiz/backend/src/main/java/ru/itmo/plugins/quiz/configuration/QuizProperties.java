package ru.itmo.plugins.quiz.configuration;

import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("quiz")
public record QuizProperties(Host host, StreamApi streamApi, Encryption encryption) {
  public QuizProperties {
    if (host == null || streamApi == null || encryption == null) {
      throw new IllegalArgumentException(
          "Quiz host, StreamAPI and encryption configuration is required");
    }
  }

  public record Host(
      URI baseUrl,
      Path serviceKeyFile,
      Duration connectTimeout,
      Duration requestTimeout,
      URI apiBaseUrl) {
    public Host {
      if (baseUrl == null
          || !("https".equals(baseUrl.getScheme())
              || "http://meet:6080/meet".equals(baseUrl.toString()))
          || baseUrl.getHost() == null
          || baseUrl.getUserInfo() != null
          || baseUrl.getQuery() != null
          || baseUrl.getFragment() != null
          || apiBaseUrl == null
          || !"https".equals(apiBaseUrl.getScheme())
          || apiBaseUrl.getHost() == null
          || apiBaseUrl.getUserInfo() != null
          || apiBaseUrl.getQuery() != null
          || apiBaseUrl.getFragment() != null
          || !apiBaseUrl.normalize().equals(apiBaseUrl)
          || apiBaseUrl.toString().endsWith("/")) {
        throw new IllegalArgumentException("Invalid Meet address or public API URL");
      }
      checkTimeout(connectTimeout);
      checkTimeout(requestTimeout);
    }
  }

  public record StreamApi(
      String target, Path tlsCaFile, Map<String, String> metadata, Duration connectTimeout) {
    public StreamApi {
      if (target == null || !target.matches("[a-zA-Z0-9.-]+:[0-9]{1,5}")) {
        throw new IllegalArgumentException("StreamAPI requires a host:port target");
      }
      int port = Integer.parseInt(target.substring(target.lastIndexOf(':') + 1));
      if (port < 1 || port > 65535) throw new IllegalArgumentException("Invalid StreamAPI port");
      metadata = metadata == null ? Map.of() : Map.copyOf(metadata);
      if (!Set.of("x-plugin-version", "x-client-name").containsAll(metadata.keySet())
          || metadata.values().stream().anyMatch(v -> !v.matches("[a-zA-Z0-9._-]{1,100}"))) {
        throw new IllegalArgumentException("StreamAPI metadata is outside the allowlist");
      }
      checkTimeout(connectTimeout);
    }
  }

  public record Encryption(String activeKeyId, Map<String, Path> keyFiles) {
    public Encryption {
      keyFiles = keyFiles == null ? Map.of() : Map.copyOf(keyFiles);
      if (activeKeyId == null
          || !activeKeyId.matches("[a-zA-Z0-9_-]{1,64}")
          || (keyFiles.isEmpty() ? !"primary".equals(activeKeyId) : !keyFiles.containsKey(activeKeyId))) {
        throw new IllegalArgumentException("An active encryption key is required");
      }
    }

    public Set<String> keyIds() {
      return keyFiles.isEmpty() ? Set.of("primary") : keyFiles.keySet();
    }
  }

  private static void checkTimeout(Duration timeout) {
    if (timeout == null
        || timeout.isNegative()
        || timeout.isZero()
        || timeout.compareTo(Duration.ofSeconds(4)) > 0) {
      throw new IllegalArgumentException(
          "Integration timeout must be greater than zero and at most four seconds");
    }
  }
}
