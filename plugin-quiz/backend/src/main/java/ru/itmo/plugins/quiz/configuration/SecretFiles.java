package ru.itmo.plugins.quiz.configuration;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.cert.CertificateFactory;
import java.util.Arrays;
import java.util.Base64;
import org.springframework.stereotype.Component;

/** Validate credentials before accepting traffic without logging their values. */
@Component
public final class SecretFiles {
  public SecretFiles(QuizProperties properties) {
    if (meetKey(properties.host()).length() < 32) {
      throw new IllegalStateException("Meet service key must contain at least 32 characters");
    }
    for (String id : properties.encryption().keyIds()) {
      Arrays.fill(encryptionKey(properties.encryption(), id), (byte) 0);
    }
    Path ca = properties.streamApi().tlsCaFile();
    if (ca != null) {
      try (var input = Files.newInputStream(ca)) {
        if (CertificateFactory.getInstance("X.509").generateCertificates(input).isEmpty()) {
          throw new IllegalStateException("StreamAPI CA file contains no certificates");
        }
      } catch (Exception exception) {
        throw new IllegalStateException("Cannot load StreamAPI CA certificates");
      }
    }
  }

  public static String meetKey(QuizProperties.Host host) {
    return read(host.serviceKeyFile(), "QUIZ_MEET_SERVICE_KEY");
  }

  public static byte[] encryptionKey(QuizProperties.Encryption settings, String id) {
    String value = read(settings.keyFiles().get(id), "QUIZ_ENCRYPTION_KEY");
    try {
      byte[] key = Base64.getDecoder().decode(value);
      if (key.length == 32) return key;
      Arrays.fill(key, (byte) 0);
      throw new IllegalArgumentException();
    } catch (IllegalArgumentException exception) {
      throw new IllegalStateException("Encryption key must be a base64 encoded AES-256 key");
    }
  }

  private static String read(Path path, String variable) {
    String file = System.getenv(variable + "_FILE");
    if (path == null && file != null) path = Path.of(file);
    if (path == null) {
      String value = System.getenv(variable);
      if (value == null || value.isBlank() || value.length() > 4096) {
        throw new IllegalStateException("Missing or invalid " + variable);
      }
      return value.strip();
    }

    try (var input = Files.newInputStream(path)) {
      byte[] bytes = input.readNBytes(4097);
      if (bytes.length > 4096) throw new IOException();
      try {
        return new String(bytes, StandardCharsets.UTF_8).strip();
      } finally {
        Arrays.fill(bytes, (byte) 0);
      }
    } catch (IOException exception) {
      throw new IllegalStateException("Cannot read integration secret file");
    }
  }
}
