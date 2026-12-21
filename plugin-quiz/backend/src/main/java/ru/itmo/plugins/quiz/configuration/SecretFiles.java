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
    byte[] serviceKey = read(properties.host().serviceKeyFile());
    try {
      if (new String(serviceKey, StandardCharsets.UTF_8).strip().length() < 32) {
        throw new IllegalStateException("Meet service key must contain at least 32 characters");
      }
    } finally {
      Arrays.fill(serviceKey, (byte) 0);
    }
    for (Path path : properties.encryption().keyFiles().values()) validateEncryptionKey(path);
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

  private static void validateEncryptionKey(Path path) {
    byte[] encoded = read(path);
    byte[] key = null;
    try {
      key = Base64.getDecoder().decode(new String(encoded, StandardCharsets.US_ASCII).strip());
      if (key.length != 32) throw new IllegalArgumentException();
    } catch (IllegalArgumentException exception) {
      throw new IllegalStateException("Encryption key must be a base64 encoded AES-256 key");
    } finally {
      Arrays.fill(encoded, (byte) 0);
      if (key != null) Arrays.fill(key, (byte) 0);
    }
  }

  public static String readText(Path path) {
    byte[] bytes = read(path);
    try {
      return new String(bytes, StandardCharsets.UTF_8).strip();
    } finally {
      Arrays.fill(bytes, (byte) 0);
    }
  }

  private static byte[] read(Path path) {
    String variable = switch (path.toString()) {
      case "env:QUIZ_MEET_SERVICE_KEY" -> "QUIZ_MEET_SERVICE_KEY";
      case "env:QUIZ_ENCRYPTION_KEY" -> "QUIZ_ENCRYPTION_KEY";
      default -> null;
    };
    if (variable != null) {
      String value = System.getenv(variable);
      if (value == null || value.isBlank() || value.length() > 4096) {
        throw new IllegalStateException("Missing or invalid " + variable);
      }
      return value.getBytes(StandardCharsets.UTF_8);
    }


    try (var input = Files.newInputStream(path)) {
      byte[] bytes = input.readNBytes(4097);
      if (bytes.length > 4096) throw new IOException();
      return bytes;
    } catch (IOException exception) {
      throw new IllegalStateException("Cannot read integration secret file");
    }
  }
}
