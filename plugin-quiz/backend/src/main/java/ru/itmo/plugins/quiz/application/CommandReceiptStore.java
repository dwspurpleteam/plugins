package ru.itmo.plugins.quiz.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import ru.itmo.plugins.quiz.platform.LaunchPrincipal;
import tools.jackson.databind.json.JsonMapper;

/** Activation lock serializes receipts and all mutations; failures never acknowledge uncommitted writes. */
public final class CommandReceiptStore {
  public record Outcome(int status, String code, Map<String, Object> result) {
    public Outcome {
      result = Map.copyOf(result);
    }

    public static Outcome success(Map<String, Object> result) {
      return new Outcome(200, "OK", result);
    }

    public static Outcome rejected(String code) {
      return new Outcome(409, code, Map.of());
    }
  }

  private io.micrometer.core.instrument.MeterRegistry metrics;

  public void metrics(io.micrometer.core.instrument.MeterRegistry metrics) {
    this.metrics = metrics;
  }

  private final JdbcTemplate jdbc;
  private final TransactionTemplate transactions;
  private final java.util.function.Consumer<ru.itmo.plugins.quiz.realtime.MutationNotice>
      notifications;
  private final JsonMapper json = JsonMapper.builder().build();

  public CommandReceiptStore(JdbcTemplate jdbc, TransactionTemplate transactions) {
    this(jdbc, transactions, ignored -> {});
  }

  public CommandReceiptStore(
      JdbcTemplate jdbc,
      TransactionTemplate transactions,
      java.util.function.Consumer<ru.itmo.plugins.quiz.realtime.MutationNotice> notifications) {
    this.jdbc = jdbc;
    this.transactions = transactions;
    this.notifications = notifications;
  }

  public Map<String, Object> execute(
      LaunchPrincipal principal,
      UUID request,
      String kind,
      Map<String, Object> payload,
      Supplier<Outcome> work) {
    long started = System.nanoTime();
    try {
      return executeStored(principal, request, kind, payload, work);
    } finally {
      if (metrics != null)
        metrics
            .timer("quiz.command.duration", "operation", kind.split(":", 2)[0])
            .record(System.nanoTime() - started, java.util.concurrent.TimeUnit.NANOSECONDS);
    }
  }

  private Map<String, Object> executeStored(
      LaunchPrincipal principal,
      UUID request,
      String kind,
      Map<String, Object> payload,
      Supplier<Outcome> work) {
    if (request == null) throw new QuizFailure(422, "REQUEST_ID_REQUIRED");
    byte[] hash = hash(Map.of("kind", kind, "payload", payload));
    var replayed = new java.util.concurrent.atomic.AtomicBoolean();
    Outcome outcome =
        transactions.execute(
            status -> {
              lock(principal);
              var receipts =
                  jdbc.queryForList(
                      "SELECT kind,payload_hash,http_status,outcome_code,result_json::text FROM command_receipt WHERE activation_id=? AND subject_id=? AND request_id=?",
                      principal.activationId(),
                      principal.subjectId(),
                      request);
              if (!receipts.isEmpty()) {
                var previous = receipts.getFirst();
                if (!kind.equals(previous.get("kind"))
                    || !MessageDigest.isEqual(hash, (byte[]) previous.get("payload_hash")))
                  return Outcome.rejected("REQUEST_ID_REUSED");
                replayed.set(true);
                return new Outcome(
                    ((Number) previous.get("http_status")).intValue(),
                    (String) previous.get("outcome_code"),
                    json.readValue(
                        (String) previous.get("result_json"),
                        new tools.jackson.core.type.TypeReference<Map<String, Object>>() {}));
              }
              Outcome result = work.get();
              if (result.status() < 500)
                jdbc.update(
                    """
                INSERT INTO command_receipt(activation_id,subject_id,request_id,kind,payload_hash,outcome_code,http_status,result_json)
                VALUES (?,?,?,?,?,?,?,?::jsonb)
                """,
                    principal.activationId(),
                    principal.subjectId(),
                    request,
                    kind,
                    hash,
                    result.code(),
                    result.status(),
                    json.writeValueAsString(result.result()));
              if (result.status() < 400)
                ru.itmo.plugins.quiz.realtime.MutationNotice.afterCommit(
                    notifications,
                    new ru.itmo.plugins.quiz.realtime.MutationNotice(
                        principal.activationId(),
                        kind.startsWith("ANSWER:") ? principal.subjectId() : null,
                        kind.contains("TEMPLATE"),
                        false));
              return result;
            });
    if (metrics != null)
      metrics
          .counter(
              "quiz.command.outcomes",
              "operation",
              kind.split(":", 2)[0],
              "outcome",
              outcome.status() >= 400 ? "rejected" : replayed.get() ? "duplicate" : "accepted")
          .increment();
    QuizAudit.outcome(
        principal,
        request,
        kind,
        payload,
        outcome.status() >= 400 ? outcome.code() : replayed.get() ? "DUPLICATE" : "ACCEPTED");
    if (outcome.status() >= 400) throw new QuizFailure(outcome.status(), outcome.code());
    return json.readValue(
        json.writeValueAsString(outcome.result()),
        new tools.jackson.core.type.TypeReference<Map<String, Object>>() {});
  }

  public void lock(LaunchPrincipal principal) {
    long started = System.nanoTime();
    var rows =
        jdbc.queryForList(
            "SELECT status,call_id,room_id FROM activation WHERE id=? FOR UPDATE",
            principal.activationId());
    if (metrics != null)
      metrics
          .timer("quiz.db.activation.lock.duration")
          .record(System.nanoTime() - started, java.util.concurrent.TimeUnit.NANOSECONDS);
    if (rows.size() != 1) throw new QuizFailure(404, "ACTIVATION_NOT_FOUND");
    var row = rows.getFirst();
    if (!principal.expiresAt().isAfter(java.time.Instant.now()))
      throw new QuizFailure(401, "GRANT_EXPIRED");
    if (!"ACTIVE".equals(row.get("status"))
        || !principal.callId().equals(row.get("call_id"))
        || !principal.roomId().equals(row.get("room_id"))) {
      throw new QuizFailure(404, "ACTIVATION_BINDING_MISMATCH");
    }
  }

  public static void require(LaunchPrincipal principal, String permission) {
    if (principal == null
        || !principal.permissions().contains(permission)
        || ("quiz:manage".equals(permission) && !"moderator".equals(principal.role())))
      throw new QuizFailure(403, "ACCESS_DENIED");
  }

  private byte[] hash(Object value) {
    try {
      return MessageDigest.getInstance("SHA-256")
          .digest(json.writeValueAsString(canonical(value)).getBytes(StandardCharsets.UTF_8));
    } catch (java.security.NoSuchAlgorithmException impossible) {
      throw new IllegalStateException("SHA-256 unavailable");
    }
  }

  private static Object canonical(Object value) {
    if (value instanceof Map<?, ?> map) {
      var sorted = new java.util.TreeMap<String, Object>();
      map.forEach((key, item) -> sorted.put((String) key, canonical(item)));
      return sorted;
    }
    if (value instanceof java.util.List<?> list)
      return list.stream().map(CommandReceiptStore::canonical).toList();
    if (value instanceof Number number)
      return new java.math.BigDecimal(number.toString()).stripTrailingZeros();
    return value;
  }
}
