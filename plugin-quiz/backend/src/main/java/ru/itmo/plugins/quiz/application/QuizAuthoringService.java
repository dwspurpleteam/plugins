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
import ru.itmo.plugins.quiz.domain.QuizDefinition.*;
import ru.itmo.plugins.quiz.platform.LaunchPrincipal;
import tools.jackson.databind.json.JsonMapper;

public final class QuizAuthoringService {
  private final JdbcTemplate jdbc;
  private final TransactionTemplate transactions;
  private final CommandReceiptStore receipts;
  private final DefinitionParser parser = new DefinitionParser();
  private final JsonMapper json = JsonMapper.builder().build();

  public QuizAuthoringService(
      JdbcTemplate jdbc, TransactionTemplate transactions, CommandReceiptStore receipts) {
    this.jdbc = jdbc;
    this.transactions = transactions;
    this.receipts = receipts;
  }

  public Map<String, Object> create(LaunchPrincipal principal, Map<String, Object> input) {
    CommandReceiptStore.require(principal, "quiz:manage");
    fields(
        input,
        Set.of(
            "requestId",
            "format",
            "definition",
            "templateId",
            "expectedTemplateVersion",
            "saveAs"));
    UUID request = uuid(input.get("requestId"));
    String state = saveAs(input.get("saveAs"));
    boolean template = input.containsKey("templateId");
    if (template == input.containsKey("definition")
        || (!template && input.containsKey("expectedTemplateVersion")))
      throw new QuizFailure(422, "INVALID_CREATE_SOURCE");
    String format = input.containsKey("format") ? String.valueOf(input.get("format")) : "import-v1";
    if (!Set.of("import-v1", "authoring-v1").contains(format))
      throw new QuizFailure(422, "INVALID_FORMAT");
    QuizDefinition direct =
        template ? null : parse(format, object(input.get("definition")), false, state);
    UUID templateId = template ? uuid(input.get("templateId")) : null;
    Long templateVersion = template ? version(input.get("expectedTemplateVersion")) : null;
    return receipts.execute(
        principal,
        request,
        "CREATE_QUIZ",
        input,
        () -> {
          if (jdbc.queryForObject(
                  "SELECT count(*) FROM quiz WHERE activation_id=? AND state IN ('DRAFT','READY','RUNNING')",
                  Integer.class,
                  principal.activationId())
              > 0) {
            return CommandReceiptStore.Outcome.rejected("QUIZ_ALREADY_EXISTS");
          }
          QuizDefinition definition = direct;
          if (template) {
            var rows =
                jdbc.queryForList(
                    "SELECT state,definition_json::text,version FROM quiz_template WHERE id=? AND room_id=? FOR UPDATE",
                    templateId,
                    principal.roomId());
            if (rows.size() != 1)
              return new CommandReceiptStore.Outcome(404, "TEMPLATE_NOT_FOUND", Map.of());
            var row = rows.getFirst();
            if (((Number) row.get("version")).longValue() != templateVersion)
              return CommandReceiptStore.Outcome.rejected("TEMPLATE_VERSION_CONFLICT");
            if (!"READY".equals(row.get("state")))
              return CommandReceiptStore.Outcome.rejected("TEMPLATE_NOT_READY");
            definition =
                parser.authoring(
                    json.readValue(
                        (String) row.get("definition_json"),
                        new tools.jackson.core.type.TypeReference<Map<String, Object>>() {}),
                    true,
                    true);
            definition = freshIds(definition);
          }
          UUID id = UUID.randomUUID();
          jdbc.update(
              "INSERT INTO quiz(id,activation_id,state,source_template_id,source_template_version) VALUES (?,?,?,?,?)",
              id,
              principal.activationId(),
              state,
              templateId,
              templateVersion);
          persist(id, definition);
          return new CommandReceiptStore.Outcome(
              201, "OK", ack(request, quiz(principal, id, true)));
        });
  }

  public Map<String, Object> update(LaunchPrincipal principal, UUID id, Map<String, Object> input) {
    CommandReceiptStore.require(principal, "quiz:manage");
    fields(input, Set.of("requestId", "expectedControlVersion", "definition"));
    UUID request = uuid(input.get("requestId"));
    long expected = version(input.get("expectedControlVersion"));
    Map<String, Object> raw = object(input.get("definition"));
    var parsed = parser.authoring(raw, true, false);
    return receipts.execute(
        principal,
        request,
        "UPDATE_QUIZ:" + id,
        input,
        () -> {
          var row = quiz(principal, id, true);
          if (!editable(row)) return CommandReceiptStore.Outcome.rejected("QUIZ_NOT_EDITABLE");
          if (((Number) row.get("control_version")).longValue() != expected)
            return CommandReceiptStore.Outcome.rejected("CONTROL_VERSION_CONFLICT");
          if ("READY".equals(row.get("state"))) parser.requireReady(parsed);
          ownership(id, raw);
          persist(id, parsed);
          jdbc.update(
              "UPDATE quiz SET control_version=control_version+1,state_version=state_version+1 WHERE id=?",
              id);
          return CommandReceiptStore.Outcome.success(ack(request, quiz(principal, id, true)));
        });
  }

  public Map<String, Object> ready(LaunchPrincipal principal, UUID id, Map<String, Object> input) {
    CommandReceiptStore.require(principal, "quiz:manage");
    fields(input, Set.of("requestId", "expectedControlVersion"));
    UUID request = uuid(input.get("requestId"));
    long expected = version(input.get("expectedControlVersion"));
    return receipts.execute(
        principal,
        request,
        "READY_QUIZ:" + id,
        input,
        () -> {
          var row = quiz(principal, id, true);
          if (!editable(row)) return CommandReceiptStore.Outcome.rejected("QUIZ_NOT_EDITABLE");
          if (((Number) row.get("control_version")).longValue() != expected)
            return CommandReceiptStore.Outcome.rejected("CONTROL_VERSION_CONFLICT");
          parser.requireReady(load(row));
          jdbc.update(
              "UPDATE quiz SET state='READY',control_version=control_version+1,state_version=state_version+1 WHERE id=?",
              id);
          return CommandReceiptStore.Outcome.success(ack(request, quiz(principal, id, true)));
        });
  }

  public Map<String, Object> definition(LaunchPrincipal principal, UUID id) {
    CommandReceiptStore.require(principal, "quiz:manage");
    return transactions.execute(
        status -> {
          receipts.lock(principal);
          var row = quiz(principal, id, false);
          return Map.of(
              "definition",
              authoring(load(row)),
              "controlVersion",
              row.get("control_version"),
              "stateVersion",
              row.get("state_version"));
        });
  }

  public Map<String, Object> export(LaunchPrincipal principal, UUID id) {
    CommandReceiptStore.require(principal, "quiz:manage");
    return transactions.execute(
        status -> {
          receipts.lock(principal);
          var row = quiz(principal, id, false);
          if ("DRAFT".equals(row.get("state"))) throw new QuizFailure(409, "NOT_READY");
          return parser.export(load(row));
        });
  }

  public Map<String, Object> validate(LaunchPrincipal principal, Map<String, Object> input) {
    CommandReceiptStore.require(principal, "quiz:manage");
    fields(input, Set.of("definition"));
    try {
      var imported = parser.portable(object(input.get("definition")));
      return Map.of(
          "valid",
          true,
          "errors",
          List.of(),
          "warnings",
          imported.warnings().stream()
              .map(
                  code ->
                      Map.of(
                          "path", "definition", "code", code, "message", "Unknown fields ignored"))
              .toList(),
          "normalizedDefinition",
          parser.export(imported.definition()));
    } catch (DefinitionParser.InvalidDefinition invalid) {
      return Map.of(
          "valid",
          false,
          "errors",
          List.of(
              Map.of(
                  "path",
                  invalid.field(),
                  "code",
                  "INVALID_DEFINITION",
                  "message",
                  "Invalid definition field")),
          "warnings",
          List.of());
    }
  }

  private QuizDefinition parse(String format, Map<String, Object> raw, boolean ids, String state) {
    if ("import-v1".equals(format)) {
      if (!"READY".equals(state)) throw new QuizFailure(422, "IMPORT_REQUIRES_READY");
      return parser.portable(raw).definition();
    }
    return parser.authoring(raw, ids, "READY".equals(state));
  }

  private void ownership(UUID quiz, Map<String, Object> raw) {
    for (Object value : (List<?>) raw.get("questions")) {
      var question = object(value);
      UUID questionId = question.containsKey("id") ? uuid(question.get("id")) : null;
      if (questionId != null
          && jdbc.queryForObject(
                  "SELECT count(*) FROM question WHERE id=? AND quiz_id=?",
                  Integer.class,
                  questionId,
                  quiz)
              != 1) throw new QuizFailure(422, "QUESTION_NOT_FOUND");
      for (Object item : (List<?>) question.get("options")) {
        var option = object(item);
        if (option.containsKey("id")
            && (questionId == null
                || jdbc.queryForObject(
                        "SELECT count(*) FROM question_option WHERE id=? AND question_id=?",
                        Integer.class,
                        uuid(option.get("id")),
                        questionId)
                    != 1)) throw new QuizFailure(422, "OPTION_NOT_FOUND");
      }
    }
  }

  private void persist(UUID id, QuizDefinition definition) {
    var rules = definition.rules();
    jdbc.update(
        "UPDATE quiz SET title=?,timer_mode=?,seconds=?,allow_change=?,reveal=? WHERE id=?",
        definition.title(),
        rules.timerMode() == null ? null : rules.timerMode().name(),
        rules.seconds(),
        rules.allowChange(),
        rules.revealPolicy() == null ? null : rules.revealPolicy().name(),
        id);
    jdbc.update("DELETE FROM question WHERE quiz_id=?", id);
    int ordinal = 0;
    for (var question : definition.questions()) {
      jdbc.update(
          "INSERT INTO question(id,quiz_id,ordinal,text,choice_type) VALUES (?,?,?,?,?)",
          question.id(),
          id,
          ordinal++,
          question.text(),
          question.choiceType() == null ? null : question.choiceType().name());
      int position = 0;
      for (var option : question.options())
        jdbc.update(
            "INSERT INTO question_option(id,question_id,ordinal,text,is_correct) VALUES (?,?,?,?,?)",
            option.id(),
            question.id(),
            position++,
            option.text(),
            option.correct());
    }
  }

  public QuizDefinition load(Map<String, Object> row) {
    UUID id = (UUID) row.get("id");
    var options = new HashMap<UUID, ArrayList<Option>>();
    for (var option :
        jdbc.queryForList(
            "SELECT o.* FROM question_option o JOIN question q ON q.id=o.question_id WHERE q.quiz_id=? ORDER BY o.ordinal",
            id)) {
      options
          .computeIfAbsent((UUID) option.get("question_id"), ignored -> new ArrayList<>())
          .add(
              new Option(
                  (UUID) option.get("id"),
                  (String) option.get("text"),
                  (Boolean) option.get("is_correct")));
    }
    var questions =
        jdbc.queryForList("SELECT * FROM question WHERE quiz_id=? ORDER BY ordinal", id).stream()
            .map(
                q ->
                    new Question(
                        (UUID) q.get("id"),
                        (String) q.get("text"),
                        q.get("choice_type") == null
                            ? null
                            : ChoiceType.valueOf((String) q.get("choice_type")),
                        options.getOrDefault((UUID) q.get("id"), new ArrayList<>())))
            .toList();
    return new QuizDefinition(
        (String) row.get("title"),
        questions,
        new Rules(
            row.get("timer_mode") == null
                ? null
                : TimerMode.valueOf((String) row.get("timer_mode")),
            (Integer) row.get("seconds"),
            (Boolean) row.get("allow_change"),
            row.get("reveal") == null ? null : RevealPolicy.valueOf((String) row.get("reveal"))));
  }

  public Map<String, Object> quiz(LaunchPrincipal principal, UUID id, boolean lock) {
    var rows =
        jdbc.queryForList(
            "SELECT * FROM quiz WHERE id=? AND activation_id=?" + (lock ? " FOR UPDATE" : ""),
            id,
            principal.activationId());
    if (rows.size() != 1) throw new QuizFailure(404, "QUIZ_NOT_FOUND");
    return rows.getFirst();
  }

  public static Map<String, Object> authoring(QuizDefinition definition) {
    var questions = new ArrayList<Map<String, Object>>();
    for (var question : definition.questions()) {
      var data = new HashMap<String, Object>();
      data.put("id", question.id().toString());
      data.put("text", question.text());
      if (question.choiceType() != null) data.put("choiceType", question.choiceType().name());
      data.put(
          "options",
          question.options().stream()
              .map(
                  option ->
                      Map.of(
                          "id",
                          option.id().toString(),
                          "text",
                          option.text(),
                          "correct",
                          option.correct()))
              .toList());
      questions.add(data);
    }
    var rules = new HashMap<String, Object>();
    var source = definition.rules();
    if (source.timerMode() != null) rules.put("timerMode", source.timerMode().name());
    rules.put("seconds", source.seconds());
    if (source.allowChange() != null) rules.put("allowChange", source.allowChange());
    if (source.revealPolicy() != null) rules.put("revealPolicy", source.revealPolicy().name());
    return Map.of("title", definition.title(), "questions", questions, "rules", rules);
  }

  public static Map<String, Object> ack(UUID request, Map<String, Object> row) {
    return Map.of(
        "requestId",
        request.toString(),
        "quizId",
        row.get("id").toString(),
        "controlVersion",
        row.get("control_version"),
        "stateVersion",
        row.get("state_version"),
        "state",
        row.get("state"));
  }

  private static boolean editable(Map<String, Object> row) {
    return Set.of("DRAFT", "READY").contains(row.get("state"));
  }

  private static QuizDefinition freshIds(QuizDefinition source) {
    return new QuizDefinition(
        source.title(),
        source.questions().stream()
            .map(
                q ->
                    new Question(
                        UUID.randomUUID(),
                        q.text(),
                        q.choiceType(),
                        q.options().stream()
                            .map(o -> new Option(UUID.randomUUID(), o.text(), o.correct()))
                            .toList()))
            .toList(),
        source.rules());
  }

  public static UUID uuid(Object value) {
    try {
      if (!(value instanceof String text)) throw new IllegalArgumentException();
      var id = UUID.fromString(text);
      if (!id.toString().equalsIgnoreCase(text)) throw new IllegalArgumentException();
      return id;
    } catch (IllegalArgumentException invalid) {
      throw new QuizFailure(422, "INVALID_UUID");
    }
  }

  public static long version(Object value) {
    try {
      if (!(value instanceof Number number)) throw new ArithmeticException();
      long result = new java.math.BigDecimal(number.toString()).longValueExact();
      if (result < 0) throw new ArithmeticException();
      return result;
    } catch (ArithmeticException invalid) {
      throw new QuizFailure(422, "INVALID_VERSION");
    }
  }

  public static String saveAs(Object value) {
    if (!"DRAFT".equals(value) && !"READY".equals(value))
      throw new QuizFailure(422, "INVALID_STATE");
    return (String) value;
  }

  @SuppressWarnings("unchecked")
  public static Map<String, Object> object(Object value) {
    if (!(value instanceof Map<?, ?>)) throw new QuizFailure(422, "INVALID_BODY");
    return (Map<String, Object>) value;
  }

  public static void fields(Map<String, Object> input, Set<String> allowed) {
    if (input == null || !allowed.containsAll(input.keySet()))
      throw new QuizFailure(422, "INVALID_BODY");
  }
}
