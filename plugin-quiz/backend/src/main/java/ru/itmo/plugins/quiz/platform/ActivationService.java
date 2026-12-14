package ru.itmo.plugins.quiz.platform;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.transaction.support.TransactionTemplate;
import ru.itmo.plugins.quiz.persistence.ActivationRepository;
import ru.itmo.plugins.quiz.persistence.ActivationSnapshot;
import ru.itmo.plugins.quiz.persistence.PostgresClock;
import ru.itmo.plugins.quiz.persistence.QuizLifecycleRepository;
import tools.jackson.databind.json.JsonMapper;

/** Durable command decisions only. SDK connection and resource closure must happen after commit. */
public final class ActivationService {
  public record State(UUID id, String callId, String status, long generation) {}

  public static final int MAX_ACTIVE_ACTIVATIONS = 32;
  private final int activeCapacity;
  private final ActivationRepository activations;
  private final QuizLifecycleRepository lifecycle;
  private final PostgresClock clock;
  private final TransactionTemplate transactions;
  private final ActivationCredentialStore credentials;
  private java.util.function.Consumer<ru.itmo.plugins.quiz.realtime.MutationNotice> notifications =
      ignored -> {};

  public void notifications(
      java.util.function.Consumer<ru.itmo.plugins.quiz.realtime.MutationNotice> publisher) {
    notifications = publisher;
  }

  public ActivationService(
      ActivationRepository activations,
      QuizLifecycleRepository lifecycle,
      PostgresClock clock,
      TransactionTemplate transactions,
      ActivationCredentialStore credentials) {
    this(activations, lifecycle, clock, transactions, credentials, MAX_ACTIVE_ACTIVATIONS);
  }

  public ActivationService(
      ActivationRepository activations,
      QuizLifecycleRepository lifecycle,
      PostgresClock clock,
      TransactionTemplate transactions,
      ActivationCredentialStore credentials,
      int activeCapacity) {
    if (activeCapacity < 1 || activeCapacity > MAX_ACTIVE_ACTIVATIONS)
      throw new IllegalArgumentException("Invalid activation capacity");
    this.activations = activations;
    this.lifecycle = lifecycle;
    this.clock = clock;
    this.transactions = transactions;
    this.credentials = credentials;
    this.activeCapacity = activeCapacity;
  }

  public State prepare(
      UUID id,
      String callId,
      String version,
      String registry,
      String secret,
      Map<String, Object> initialContext) {
    require(id, callId, secret);
    bounded(version);
    bounded(registry);
    if (initialContext == null) throw new Conflict("INVALID_CONTROL");
    byte[] fingerprint = digest(secret);
    byte[] binding =
        digest(
            JsonMapper.builder()
                .build()
                .writeValueAsString(
                    java.util.List.of(
                        id.toString(), callId, version, registry, canonical(initialContext))));
    var encrypted = credentials.encrypt(id, callId, secret);
    return transactions.execute(
        status -> {
          activations.capacityLock(0x5155495A00000002L);
          if (!activations.existsById(id)
              && activations.countByStatusNot("STOPPED") >= activeCapacity)
            throw new IllegalStateException("Activation capacity reached");
          activations.prepare(
              id,
              callId,
              version,
              registry,
              binding,
              fingerprint,
              encrypted.ciphertext(),
              encrypted.nonce(),
              encrypted.keyId());
          var row = lock(id);
          checkCommon(row, callId, fingerprint);
          if ("STOPPED".equals(row.get("status"))) throw new Conflict("ACTIVATION_STOPPED");
          if (!MessageDigest.isEqual(binding, (byte[]) row.get("immutable_control_hash")))
            throw new Conflict("ACTIVATION_BINDING_CONFLICT");
          return state(id, row);
        });
  }

  public State stop(UUID id, String callId, String secret) {
    require(id, callId, secret);
    byte[] fingerprint = digest(secret);
    return transactions.execute(
        status -> {
          activations.tombstone(id, callId, fingerprint);
          var row = lock(id);
          checkCommon(row, callId, fingerprint);
          if (!"STOPPED".equals(row.get("status"))) {
            cancelQuizzes(lifecycle, id, "ACTIVATION_STOPPED");
            activations.stop(id, clock.now());
            ru.itmo.plugins.quiz.realtime.MutationNotice.afterCommit(
                notifications,
                new ru.itmo.plugins.quiz.realtime.MutationNotice(id, null, false, true));
            row = lock(id);
          }
          return state(id, row);
        });
  }

  public boolean connected(UUID id, long generation) {
    return activations.connected(id, generation) == 1;
  }

  public void markRecovering() {
    activations.recovering();
  }

  public void recoveryFailed(UUID id, long generation, String code) {
    if (!java.util.Set.of(
            "SDK_FAILURE", "CREDENTIAL_UNAVAILABLE", "RETRY_EXHAUSTED", "ACTIVATION_CAPACITY")
        .contains(code)) throw new IllegalArgumentException("Invalid recovery diagnostic");
    activations.failed(id, generation, code);
  }

  public void disconnected(UUID id, long generation) {
    activations.disconnected(id, generation);
  }

  public String credential(UUID id, long generation) {
    var rows =
        activations.credential(id, generation).stream().map(ActivationSnapshot::row).toList();
    if (rows.size() != 1) throw new Conflict("ACTIVATION_STOPPED");
    var row = rows.getFirst();
    String plaintext =
        credentials.decrypt(
            id,
            (String) row.get("call_id"),
            new ActivationCredentialStore.Encrypted(
                (String) row.get("secret_key_id"),
                (byte[]) row.get("secret_nonce"),
                (byte[]) row.get("activation_secret_ciphertext")));
    if (!credentials.activeKeyId().equals(row.get("secret_key_id"))) {
      // Rotation on bounded startup/recovery work; crypto only, no SDK/HTTP under the lock.
      transactions.executeWithoutResult(
          status -> {
            var current = lock(id);
            if ("STOPPED".equals(current.get("status"))
                || ((Number) current.get("generation")).longValue() != generation)
              throw new Conflict("ACTIVATION_STOPPED");
            if (!credentials.activeKeyId().equals(current.get("secret_key_id"))) {
              var rotated = credentials.encrypt(id, (String) current.get("call_id"), plaintext);
              activations.rotate(id, rotated.keyId(), rotated.nonce(), rotated.ciphertext());
            }
          });
    }
    return plaintext;
  }

  public java.util.List<State> recoverable() {
    return activations.recoverable().stream()
        .map(row -> new State(row.id(), row.callId(), row.status(), row.generation()))
        .toList();
  }

  public void authorize(LaunchPrincipal principal) {
    transactions.executeWithoutResult(
        status -> {
          var rows =
              activations.lock(principal.activationId()).stream()
                  .map(a -> a.snapshot().row())
                  .toList();
          if (rows.size() != 1) throw new Conflict("ACTIVATION_BINDING_CONFLICT");
          var row = rows.getFirst();
          if (!"ACTIVE".equals(row.get("status"))
              || !principal.callId().equals(row.get("call_id"))
              || (row.get("room_id") != null && !principal.roomId().equals(row.get("room_id"))))
            throw new Conflict("ACTIVATION_BINDING_CONFLICT");
          if (row.get("room_id") == null)
            activations.bindRoom(principal.activationId(), principal.roomId());
        });
  }

  public static void cancelQuizzes(
      QuizLifecycleRepository lifecycle, UUID activation, String reason) {
    for (var cancelled : lifecycle.cancel(activation, reason))
      ru.itmo.plugins.quiz.application.QuizAudit.afterCommit(
          cancelled.binding(), cancelled.questionId(), "QUIZ_CANCELLED", reason);
  }

  private Map<String, Object> lock(UUID id) {
    return activations.lock(id).orElseThrow().snapshot().row();
  }

  private static void checkCommon(Map<String, Object> row, String callId, byte[] fingerprint) {
    if (!callId.equals(row.get("call_id"))
        || !MessageDigest.isEqual(fingerprint, (byte[]) row.get("secret_fingerprint"))) {
      throw new Conflict("ACTIVATION_BINDING_CONFLICT");
    }
  }

  private static State state(UUID id, Map<String, Object> row) {
    return new State(
        id,
        (String) row.get("call_id"),
        (String) row.get("status"),
        ((Number) row.get("generation")).longValue());
  }

  private static void bounded(String value) {
    if (value == null || value.isEmpty() || value.codePointCount(0, value.length()) > 256)
      throw new Conflict("INVALID_CONTROL");
  }

  private static void require(UUID id, String call, String secret) {
    if (id == null || secret == null || secret.isEmpty() || secret.length() > 4096)
      throw new Conflict("INVALID_CONTROL");
    bounded(call);
  }

  private static byte[] digest(String value) {
    try {
      return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
    } catch (java.security.NoSuchAlgorithmException impossible) {
      throw new IllegalStateException("SHA-256 unavailable");
    }
  }

  private static Object canonical(Object value) {
    if (value instanceof Map<?, ?> map) {
      var sorted = new TreeMap<String, Object>();
      map.forEach(
          (key, item) -> {
            if (!(key instanceof String text)) throw new Conflict("INVALID_CONTROL");
            sorted.put(text, canonical(item));
          });
      return sorted;
    }
    if (value instanceof java.util.List<?> list) {
      var result = new ArrayList<>();
      list.forEach(item -> result.add(canonical(item)));
      return result;
    }
    if (value == null
        || value instanceof String
        || value instanceof Boolean
        || value instanceof Number) return value;
    throw new Conflict("INVALID_CONTROL");
  }

  public static final class Conflict extends RuntimeException {
    public Conflict(String code) {
      super(code);
    }
  }
}
