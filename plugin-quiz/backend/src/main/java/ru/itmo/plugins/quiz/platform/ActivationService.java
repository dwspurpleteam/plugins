package ru.itmo.plugins.quiz.platform;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** Durable command decisions only. SDK connection and resource closure must happen after commit. */
public final class ActivationService {
  public record State(UUID id, String callId, String status, long generation) {}

  public static final int MAX_ACTIVE_ACTIVATIONS = 32;
  private final int activeCapacity;
  private final JdbcTemplate jdbc;
  private final TransactionTemplate transactions;
  private final ActivationCredentialStore credentials;
  private java.util.function.Consumer<ru.itmo.plugins.quiz.realtime.MutationNotice> notifications =
      ignored -> {};

  public void notifications(
      java.util.function.Consumer<ru.itmo.plugins.quiz.realtime.MutationNotice> publisher) {
    notifications = publisher;
  }

  public ActivationService(
      JdbcTemplate jdbc, TransactionTemplate transactions, ActivationCredentialStore credentials) {
    this(jdbc, transactions, credentials, MAX_ACTIVE_ACTIVATIONS);
  }

  public ActivationService(
      JdbcTemplate jdbc,
      TransactionTemplate transactions,
      ActivationCredentialStore credentials,
      int activeCapacity) {
    if (activeCapacity < 1 || activeCapacity > MAX_ACTIVE_ACTIVATIONS)
      throw new IllegalArgumentException("Invalid activation capacity");
    this.jdbc = jdbc;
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
          jdbc.queryForObject("SELECT pg_advisory_xact_lock(?)", Object.class, 0x5155495A00000002L);
          if (jdbc.queryForObject("SELECT count(*) FROM activation WHERE id=?", Integer.class, id)
                  == 0
              && jdbc.queryForObject(
                      "SELECT count(*) FROM activation WHERE status<>'STOPPED'", Integer.class)
                  >= activeCapacity) throw new IllegalStateException("Activation capacity reached");
          jdbc.update(
              """
                INSERT INTO activation(id,plugin_id,call_id,plugin_version,registry_id,immutable_control_hash,
                    secret_fingerprint,status,sdk_status,generation,activation_secret_ciphertext,secret_nonce,secret_key_id)
                VALUES (?,'quiz',?,?,?,?,?,'STARTING','CONNECTING',1,?,?,?) ON CONFLICT DO NOTHING
                """,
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
          jdbc.update(
              """
                INSERT INTO activation(id,plugin_id,call_id,secret_fingerprint,status,sdk_status,stopped_at)
                VALUES (?,'quiz',?,?,'STOPPED','STOPPED',clock_timestamp()) ON CONFLICT DO NOTHING
                """,
              id,
              callId,
              fingerprint);
          var row = lock(id);
          checkCommon(row, callId, fingerprint);
          if (!"STOPPED".equals(row.get("status"))) {
            cancelQuizzes(jdbc, id, "ACTIVATION_STOPPED");
            jdbc.update(
                """
                    UPDATE activation SET status='STOPPED',sdk_status='STOPPED',generation=generation+1,
                        stopped_at=clock_timestamp() WHERE id=?
                    """,
                id);
            ru.itmo.plugins.quiz.realtime.MutationNotice.afterCommit(
                notifications,
                new ru.itmo.plugins.quiz.realtime.MutationNotice(id, null, false, true));
            row = lock(id);
          }
          return state(id, row);
        });
  }

  public boolean connected(UUID id, long generation) {
    return jdbc.update(
            """
            UPDATE activation SET status='ACTIVE',sdk_status='CONNECTED',recovery_diagnostic=NULL
            WHERE id=? AND generation=? AND status <> 'STOPPED'
            """,
            id,
            generation)
        == 1;
  }

  public void markRecovering() {
    jdbc.update(
        "UPDATE activation SET sdk_status='CONNECTING',recovery_diagnostic='RECOVERING',sdk_retry_count=0 WHERE status<>'STOPPED'");
  }

  public void recoveryFailed(UUID id, long generation, String code) {
    if (!java.util.Set.of(
            "SDK_FAILURE", "CREDENTIAL_UNAVAILABLE", "RETRY_EXHAUSTED", "ACTIVATION_CAPACITY")
        .contains(code)) throw new IllegalArgumentException("Invalid recovery diagnostic");
    jdbc.update(
        "UPDATE activation SET sdk_status='DEGRADED',recovery_diagnostic=?,sdk_retry_count=sdk_retry_count+1 WHERE id=? AND generation=? AND status<>'STOPPED'",
        code,
        id,
        generation);
  }

  public void disconnected(UUID id, long generation) {
    jdbc.update(
        "UPDATE activation SET sdk_status='DEGRADED' WHERE id=? AND generation=? AND status <> 'STOPPED'",
        id,
        generation);
  }

  public String credential(UUID id, long generation) {
    var rows =
        jdbc.queryForList(
            "SELECT * FROM activation WHERE id=? AND generation=? AND status <> 'STOPPED'",
            id,
            generation);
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
              jdbc.update(
                  "UPDATE activation SET secret_key_id=?,secret_nonce=?,activation_secret_ciphertext=? WHERE id=?",
                  rotated.keyId(),
                  rotated.nonce(),
                  rotated.ciphertext(),
                  id);
            }
          });
    }
    return plaintext;
  }

  public java.util.List<State> recoverable() {
    return jdbc.query(
        "SELECT id,call_id,status,generation FROM activation WHERE status <> 'STOPPED' ORDER BY created_at",
        (rs, row) ->
            new State(
                rs.getObject("id", UUID.class),
                rs.getString("call_id"),
                rs.getString("status"),
                rs.getLong("generation")));
  }

  public void authorize(LaunchPrincipal principal) {
    transactions.executeWithoutResult(
        status -> {
          var rows =
              jdbc.queryForList(
                  "SELECT status,call_id,room_id FROM activation WHERE id=? FOR UPDATE",
                  principal.activationId());
          if (rows.size() != 1) throw new Conflict("ACTIVATION_BINDING_CONFLICT");
          var row = rows.getFirst();
          if (!"ACTIVE".equals(row.get("status"))
              || !principal.callId().equals(row.get("call_id"))
              || (row.get("room_id") != null && !principal.roomId().equals(row.get("room_id"))))
            throw new Conflict("ACTIVATION_BINDING_CONFLICT");
          if (row.get("room_id") == null)
            jdbc.update(
                "UPDATE activation SET room_id=? WHERE id=?",
                principal.roomId(),
                principal.activationId());
        });
  }

  public static void cancelQuizzes(JdbcTemplate jdbc, UUID activation, String reason) {
    var cancelled =
        jdbc.queryForList(
            "SELECT id,current_question_id FROM quiz WHERE activation_id=? AND state IN ('DRAFT','READY','RUNNING') ORDER BY id FOR UPDATE",
            activation);
    var now = jdbc.queryForObject("SELECT clock_timestamp()", java.sql.Timestamp.class);
    jdbc.update(
        """
            UPDATE question SET state='CLOSED',closed_at=?,deadline=NULL,close_reason=?
            WHERE state='OPEN' AND quiz_id IN (SELECT id FROM quiz WHERE activation_id=? AND state IN ('DRAFT','READY','RUNNING'))
            """,
        now,
        reason,
        activation);
    jdbc.update(
        """
            UPDATE quiz SET state='CANCELLED',completed_at=?,quiz_deadline=NULL,end_reason=?,
                control_version=control_version+1,state_version=state_version+1
            WHERE activation_id=? AND state IN ('DRAFT','READY','RUNNING')
            """,
        now,
        reason,
        activation);
    for (var quiz : cancelled)
      ru.itmo.plugins.quiz.application.QuizAudit.afterCommit(
          jdbc,
          (UUID) quiz.get("id"),
          (UUID) quiz.get("current_question_id"),
          "QUIZ_CANCELLED",
          reason);
  }

  private Map<String, Object> lock(UUID id) {
    return jdbc.queryForMap("SELECT * FROM activation WHERE id=? FOR UPDATE", id);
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
