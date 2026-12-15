package ru.itmo.plugins.quiz.platform;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import ru.itmo.plugins.quiz.configuration.QuizProperties;

class ActivationCredentialStoreTest {
  @TempDir Path temp;

  @Test
  void authenticatesCiphertextAndBindingAndSupportsOldKeyId() throws Exception {
    Path old = temp.resolve("old"), fresh = temp.resolve("fresh");
    Files.writeString(old, Base64.getEncoder().encodeToString(new byte[32]));
    byte[] newKey = new byte[32];
    new java.security.SecureRandom().nextBytes(newKey);
    Files.writeString(fresh, Base64.getEncoder().encodeToString(newKey));
    UUID id = UUID.randomUUID();
    ActivationCredentialStore.Encrypted encrypted;
    try (var store =
        new ActivationCredentialStore(new QuizProperties.Encryption("old", Map.of("old", old)))) {
      encrypted = store.encrypt(id, "call", "secret");
      assertEquals("secret", store.decrypt(id, "call", encrypted));
      assertFalse(
          java.util.Arrays.equals(encrypted.nonce(), store.encrypt(id, "call", "secret").nonce()));
      assertThrows(
          IllegalStateException.class, () -> store.decrypt(UUID.randomUUID(), "call", encrypted));
      assertThrows(IllegalStateException.class, () -> store.decrypt(id, "other", encrypted));
      byte[] changed = encrypted.ciphertext();
      changed[0] ^= 1;
      assertThrows(
          IllegalStateException.class,
          () ->
              store.decrypt(
                  id,
                  "call",
                  new ActivationCredentialStore.Encrypted(
                      encrypted.keyId(), encrypted.nonce(), changed)));
      assertFalse(encrypted.toString().contains("secret"));
    }
    try (var rotated =
        new ActivationCredentialStore(
            new QuizProperties.Encryption("new", Map.of("old", old, "new", fresh)))) {
      assertEquals("secret", rotated.decrypt(id, "call", encrypted));
      assertEquals("new", rotated.encrypt(id, "call", "secret").keyId());
    }
  }
}
