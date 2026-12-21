package ru.itmo.plugins.quiz.platform;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import ru.itmo.plugins.quiz.configuration.QuizProperties;
import ru.itmo.plugins.quiz.configuration.SecretFiles;

/** Encrypted values only go to PostgreSQL; keys come exclusively from configured secret files. */
public final class ActivationCredentialStore implements AutoCloseable {
  public static final class Unavailable extends IllegalStateException {
    private Unavailable() {
      super("Activation credential unavailable");
    }
  }

  public static final class Encrypted {
    private final String keyId;
    private final byte[] nonce;
    private final byte[] ciphertext;

    public Encrypted(String keyId, byte[] nonce, byte[] ciphertext) {
      this.keyId = keyId;
      this.nonce = nonce.clone();
      this.ciphertext = ciphertext.clone();
    }

    public String keyId() {
      return keyId;
    }

    public byte[] nonce() {
      return nonce.clone();
    }

    public byte[] ciphertext() {
      return ciphertext.clone();
    }

    @Override
    public String toString() {
      return "Encrypted[redacted]";
    }
  }

  private final Map<String, byte[]> keys = new HashMap<>();
  private final String activeKey;
  private final SecureRandom random = new SecureRandom();

  public ActivationCredentialStore(QuizProperties.Encryption settings) {
    activeKey = settings.activeKeyId();
    try {
      for (var entry : settings.keyFiles().entrySet()) {
        byte[] key = Base64.getDecoder().decode(SecretFiles.readText(entry.getValue()));
        if (key.length != 32) {
          Arrays.fill(key, (byte) 0);
          throw new IllegalArgumentException();
        }
        keys.put(entry.getKey(), key);
      }
    } catch (Exception exception) {
      close();
      throw unavailable();
    }
  }

  public String activeKeyId() {
    return activeKey;
  }

  public synchronized Encrypted encrypt(UUID activationId, String callId, String secret) {
    if (secret == null || secret.isEmpty() || secret.length() > 4096) throw unavailable();
    byte[] nonce = new byte[12];
    random.nextBytes(nonce);
    byte[] plaintext = secret.getBytes(StandardCharsets.UTF_8);
    try {
      return new Encrypted(
          activeKey,
          nonce,
          crypt(Cipher.ENCRYPT_MODE, activeKey, nonce, activationId, callId, plaintext));
    } finally {
      Arrays.fill(plaintext, (byte) 0);
    }
  }

  public synchronized String decrypt(UUID activationId, String callId, Encrypted encrypted) {
    byte[] plaintext =
        crypt(
            Cipher.DECRYPT_MODE,
            encrypted.keyId(),
            encrypted.nonce(),
            activationId,
            callId,
            encrypted.ciphertext());
    try {
      return new String(plaintext, StandardCharsets.UTF_8);
    } finally {
      Arrays.fill(plaintext, (byte) 0);
    }
  }

  private byte[] crypt(
      int mode, String keyId, byte[] nonce, UUID activationId, String callId, byte[] input) {
    try {
      if (activationId == null
          || callId == null
          || callId.isEmpty()
          || nonce.length != 12
          || !keys.containsKey(keyId)) throw unavailable();
      var cipher = Cipher.getInstance("AES/GCM/NoPadding");
      cipher.init(
          mode, new SecretKeySpec(keys.get(keyId), "AES"), new GCMParameterSpec(128, nonce));
            // UUID has fixed width; length-prefixed UTF-8 call prevents ambiguous AAD concatenations.
            byte[] call = callId.getBytes(StandardCharsets.UTF_8);
      cipher.updateAAD(
          java.nio.ByteBuffer.allocate(16 + 4 + call.length)
              .putLong(activationId.getMostSignificantBits())
              .putLong(activationId.getLeastSignificantBits())
              .putInt(call.length)
              .put(call)
              .array());
      return cipher.doFinal(input);
    } catch (Exception exception) {
      throw unavailable();
    }
  }

  private static Unavailable unavailable() {
    return new Unavailable();
  }

  @Override
  public synchronized void close() {
    keys.values().forEach(key -> Arrays.fill(key, (byte) 0));
    keys.clear();
  }
}
