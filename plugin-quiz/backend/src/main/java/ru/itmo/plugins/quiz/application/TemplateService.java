package ru.itmo.plugins.quiz.application;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import ru.itmo.plugins.quiz.domain.DefinitionParser;
import ru.itmo.plugins.quiz.domain.QuizDefinition;
import ru.itmo.plugins.quiz.platform.LaunchPrincipal;
import tools.jackson.databind.json.JsonMapper;

public final class TemplateService {
  private final JdbcTemplate jdbc;
  private final TransactionTemplate transactions;
  private final CommandReceiptStore receipts;
  private final DefinitionParser parser = new DefinitionParser();
  private final JsonMapper json = JsonMapper.builder().build();

  public TemplateService(
      JdbcTemplate jdbc, TransactionTemplate transactions, CommandReceiptStore receipts) {
    this.jdbc = jdbc;
    this.transactions = transactions;
    this.receipts = receipts;
  }

  public Map<String, Object> create(LaunchPrincipal principal, Map<String, Object> input) {
    CommandReceiptStore.require(principal, "quiz:manage");
    QuizAuthoringService.fields(input, Set.of("requestId", "definition", "format", "saveAs"));
    UUID request = QuizAuthoringService.uuid(input.get("requestId"));
    String state = QuizAuthoringService.saveAs(input.get("saveAs"));
    var raw = QuizAuthoringService.object(input.get("definition"));
    QuizDefinition definition;
    if ("import-v1".equals(input.get("format"))) {
      if (!"READY".equals(state)) throw new QuizFailure(422, "IMPORT_REQUIRES_READY");
      definition = parser.portable(raw).definition();
    } else if ("authoring-v1".equals(input.get("format")))
      definition = parser.authoring(raw, false, "READY".equals(state));
    else throw new QuizFailure(422, "INVALID_FORMAT");
    return receipts.execute(
        principal,
        request,
        "CREATE_TEMPLATE",
        input,
        () -> {
          UUID id = UUID.randomUUID();
          jdbc.update(
              "INSERT INTO quiz_template(id,room_id,state,title,definition_json,created_by,updated_by) VALUES (?,?,?,?,?::jsonb,?,?)",
              id,
              principal.roomId(),
              state,
              definition.title(),
              json.writeValueAsString(QuizAuthoringService.authoring(definition)),
              principal.subjectId(),
              principal.subjectId());
          return new CommandReceiptStore.Outcome(
              201, "OK", Map.of("templateId", id.toString(), "version", 0, "state", state));
        });
  }

  public Map<String, Object> update(LaunchPrincipal principal, UUID id, Map<String, Object> input) {
    CommandReceiptStore.require(principal, "quiz:manage");
    QuizAuthoringService.fields(
        input, Set.of("requestId", "expectedTemplateVersion", "definition", "saveAs"));
    UUID request = QuizAuthoringService.uuid(input.get("requestId"));
    long expected = QuizAuthoringService.version(input.get("expectedTemplateVersion"));
    String state = QuizAuthoringService.saveAs(input.get("saveAs"));
    var raw = QuizAuthoringService.object(input.get("definition"));
    var definition = parser.authoring(raw, true, "READY".equals(state));
    return receipts.execute(
        principal,
        request,
        "UPDATE_TEMPLATE:" + id,
        input,
        () -> {
          var previous = row(principal, id, true);
          if (((Number) previous.get("version")).longValue() != expected)
            return CommandReceiptStore.Outcome.rejected("TEMPLATE_VERSION_CONFLICT");
          ownership(definition(previous), raw);
          jdbc.update(
              "UPDATE quiz_template SET state=?,title=?,definition_json=?::jsonb,version=version+1,updated_by=?,updated_at=clock_timestamp() WHERE id=?",
              state,
              definition.title(),
              json.writeValueAsString(QuizAuthoringService.authoring(definition)),
              principal.subjectId(),
              id);
          return CommandReceiptStore.Outcome.success(
              Map.of("templateId", id.toString(), "version", expected + 1, "state", state));
        });
  }

  public Map<String, Object> delete(LaunchPrincipal principal, UUID id, Map<String, Object> input) {
    CommandReceiptStore.require(principal, "quiz:manage");
    QuizAuthoringService.fields(input, Set.of("requestId", "expectedTemplateVersion"));
    UUID request = QuizAuthoringService.uuid(input.get("requestId"));
    long expected = QuizAuthoringService.version(input.get("expectedTemplateVersion"));
    return receipts.execute(
        principal,
        request,
        "DELETE_TEMPLATE:" + id,
        input,
        () -> {
          var row = row(principal, id, true);
          if (((Number) row.get("version")).longValue() != expected)
            return CommandReceiptStore.Outcome.rejected("TEMPLATE_VERSION_CONFLICT");
          jdbc.update("DELETE FROM quiz_template WHERE id=?", id);
          return CommandReceiptStore.Outcome.success(
              Map.of("templateId", id.toString(), "version", expected, "deleted", true));
        });
  }

  public Map<String, Object> get(LaunchPrincipal principal, UUID id) {
    CommandReceiptStore.require(principal, "quiz:manage");
    return transactions.execute(
        status -> {
          receipts.lock(principal);
          var row = row(principal, id, false);
          return Map.of(
              "templateId",
              id.toString(),
              "version",
              row.get("version"),
              "state",
              row.get("state"),
              "definition",
              QuizAuthoringService.authoring(definition(row)));
        });
  }

  public Map<String, Object> export(LaunchPrincipal principal, UUID id) {
    CommandReceiptStore.require(principal, "quiz:manage");
    return transactions.execute(
        status -> {
          receipts.lock(principal);
          var row = row(principal, id, false);
          if ("DRAFT".equals(row.get("state"))) throw new QuizFailure(409, "NOT_READY");
          return parser.export(definition(row));
        });
  }

  public Map<String, Object> list(LaunchPrincipal principal, String cursor, int limit) {
    CommandReceiptStore.require(principal, "quiz:manage");
    if (limit < 1 || limit > 50) throw new QuizFailure(422, "INVALID_LIMIT");
    java.time.Instant after = null;
    UUID afterId = null;
    if (cursor != null) {
      try {
        if (cursor.length() > 256) throw new IllegalArgumentException();
        String[] parts =
            new String(
                    java.util.Base64.getUrlDecoder().decode(cursor),
                    java.nio.charset.StandardCharsets.UTF_8)
                .split("\\|", -1);
        if (parts.length != 2) throw new IllegalArgumentException();
        after = java.time.Instant.parse(parts[0]);
        afterId = UUID.fromString(parts[1]);
      } catch (RuntimeException invalid) {
        throw new QuizFailure(422, "INVALID_CURSOR");
      }
    }
    var position = after;
    var positionId = afterId;
    return transactions.execute(
        status -> {
          receipts.lock(principal);
          List<Map<String, Object>> rows =
              position == null
                  ? jdbc.queryForList(
                      "SELECT id,title,state,version,updated_at FROM quiz_template WHERE room_id=? ORDER BY updated_at DESC,id LIMIT ?",
                      principal.roomId(),
                      limit + 1)
                  : jdbc.queryForList(
                      "SELECT id,title,state,version,updated_at FROM quiz_template WHERE room_id=? AND (updated_at < ? OR (updated_at=? AND id>?)) ORDER BY updated_at DESC,id LIMIT ?",
                      principal.roomId(),
                      java.sql.Timestamp.from(position),
                      java.sql.Timestamp.from(position),
                      positionId,
                      limit + 1);
          var items = new ArrayList<Map<String, Object>>();
          for (var row : rows.subList(0, Math.min(limit, rows.size())))
            items.add(
                Map.of(
                    "templateId",
                    row.get("id").toString(),
                    "title",
                    row.get("title"),
                    "state",
                    row.get("state"),
                    "version",
                    row.get("version"),
                    "updatedAt",
                    ((java.sql.Timestamp) row.get("updated_at")).toInstant().toString()));
          var response = new HashMap<String, Object>();
          response.put("items", items);
          response.put("nextCursor", null);
          if (rows.size() > limit) {
            var last = rows.get(limit - 1);
            String value =
                ((java.sql.Timestamp) last.get("updated_at")).toInstant() + "|" + last.get("id");
            response.put(
                "nextCursor",
                java.util.Base64.getUrlEncoder()
                    .withoutPadding()
                    .encodeToString(value.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
          }
          return response;
        });
  }

  private Map<String, Object> row(LaunchPrincipal principal, UUID id, boolean lock) {
    var rows =
        jdbc.queryForList(
            "SELECT *,definition_json::text AS definition_text FROM quiz_template WHERE id=? AND room_id=?"
                + (lock ? " FOR UPDATE" : ""),
            id,
            principal.roomId());
    if (rows.size() != 1) throw new QuizFailure(404, "TEMPLATE_NOT_FOUND");
    return rows.getFirst();
  }

  private QuizDefinition definition(Map<String, Object> row) {
    return parser.authoring(
        json.readValue(
            (String) row.get("definition_text"),
            new tools.jackson.core.type.TypeReference<Map<String, Object>>() {}),
        true,
        "READY".equals(row.get("state")));
  }

  private static void ownership(QuizDefinition previous, Map<String, Object> raw) {
    var questions =
        previous.questions().stream()
            .collect(
                java.util.stream.Collectors.toMap(
                    QuizDefinition.Question::id,
                    q ->
                        q.options().stream()
                            .map(QuizDefinition.Option::id)
                            .collect(java.util.stream.Collectors.toSet())));
    for (Object value : (List<?>) raw.get("questions")) {
      var question = QuizAuthoringService.object(value);
      UUID id = question.containsKey("id") ? QuizAuthoringService.uuid(question.get("id")) : null;
      if (id != null && !questions.containsKey(id))
        throw new QuizFailure(422, "QUESTION_NOT_FOUND");
      for (Object item : (List<?>) question.get("options")) {
        var option = QuizAuthoringService.object(item);
        if (option.containsKey("id")
            && (id == null
                || !questions.get(id).contains(QuizAuthoringService.uuid(option.get("id")))))
          throw new QuizFailure(422, "OPTION_NOT_FOUND");
      }
    }
  }
}
