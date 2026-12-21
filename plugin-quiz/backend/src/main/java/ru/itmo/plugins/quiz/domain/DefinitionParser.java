package ru.itmo.plugins.quiz.domain;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import ru.itmo.plugins.quiz.domain.QuizDefinition.*;
import tools.jackson.databind.json.JsonMapper;

public final class DefinitionParser {
  public record Imported(QuizDefinition definition, List<String> warnings) {}

  public static final class InvalidDefinition extends RuntimeException {
    private final String field;

    public InvalidDefinition(String field) {
      super("Invalid quiz definition");
      this.field = field;
    }

    public String field() {
      return field;
    }
  }

  public QuizDefinition authoring(Map<String, Object> input, boolean allowIds, boolean ready) {
    fields(input, Set.of("title", "questions", "rules"), "definition");
    var ids = new HashSet<UUID>();
    var questions = new ArrayList<Question>();
    for (Object value : list(input.get("questions"), 1000, "questions")) {
      var question = object(value, "questions");
      fields(question, Set.of("id", "text", "choiceType", "options"), "questions");
      UUID id = id(question, allowIds, ids);
      ChoiceType choice =
          question.containsKey("choiceType")
              ? enumeration(question.get("choiceType"), ChoiceType.class, "choiceType")
              : null;
      var options = new ArrayList<Option>();
      for (Object optionValue : list(question.get("options"), 100, "options")) {
        var option = object(optionValue, "options");
        fields(option, Set.of("id", "text", "correct"), "options");
        options.add(
            new Option(
                id(option, allowIds, ids),
                optionalText(option, "text", 1000),
                option.containsKey("correct") && bool(option.get("correct"), "correct")));
      }
      if (choice == ChoiceType.SINGLE && options.stream().filter(Option::correct).count() > 1)
        throw invalid("correct");
      questions.add(new Question(id, optionalText(question, "text", 4000), choice, options));
    }
    Rules rules = new Rules(TimerMode.MANUAL, null, true, RevealPolicy.AFTER_QUIZ);
    if (input.containsKey("rules")) {
      var raw = object(input.get("rules"), "rules");
      fields(raw, Set.of("timerMode", "seconds", "allowChange", "revealPolicy"), "rules");
      TimerMode mode =
          raw.containsKey("timerMode")
              ? enumeration(raw.get("timerMode"), TimerMode.class, "timerMode")
              : null;
      Integer seconds =
          raw.get("seconds") == null ? null : integer(raw.get("seconds"), 1, 86400, "seconds");
      rules =
          new Rules(
              mode,
              mode == TimerMode.MANUAL ? null : seconds,
              raw.containsKey("allowChange") ? bool(raw.get("allowChange"), "allowChange") : null,
              raw.containsKey("revealPolicy")
                  ? enumeration(raw.get("revealPolicy"), RevealPolicy.class, "revealPolicy")
                  : null);
    }
    var definition = new QuizDefinition(optionalText(input, "title", 200), questions, rules);
    if (ready) requireReady(definition);
    return definition;
  }

  public Imported portable(Map<String, Object> input) {
    if (input == null || JsonMapper.builder().build().writeValueAsBytes(input).length > 1048576)
      throw invalid("file");
    if (input.containsKey("schemaVersion")
        && integer(input.get("schemaVersion"), 1, 1, "schemaVersion") != 1)
      throw invalid("schemaVersion");
    boolean unknown =
        !Set.of("schemaVersion", "title", "questions", "rules").containsAll(input.keySet());
    var questions = new ArrayList<Question>();
    for (Object value : list(input.get("questions"), 1000, "questions")) {
      var raw = object(value, "questions");
      unknown |= !Set.of("text", "multiple", "options", "correct").containsAll(raw.keySet());
      boolean multiple = bool(raw.get("multiple"), "multiple");
      var options = new ArrayList<Option>();
      for (Object text : list(raw.get("options"), 100, "options"))
        options.add(new Option(UUID.randomUUID(), text(text, 1000, "options"), false));
      var correct = new HashSet<Integer>();
      if (raw.containsKey("correct"))
        for (Object index : list(raw.get("correct"), 100, "correct")) {
          int ordinal = integer(index, 0, options.size() - 1, "correct");
          if (!correct.add(ordinal)) throw invalid("correct");
        }
      if (!multiple && correct.size() > 1) throw invalid("correct");
      for (int i = 0; i < options.size(); i++) {
        var option = options.get(i);
        options.set(i, new Option(option.id(), option.text(), correct.contains(i)));
      }
      questions.add(
          new Question(
              UUID.randomUUID(),
              text(raw.get("text"), 4000, "text"),
              multiple ? ChoiceType.MULTIPLE : ChoiceType.SINGLE,
              options));
    }
    var rawRules =
        input.containsKey("rules") ? object(input.get("rules"), "rules") : Map.<String, Object>of();
    fields(rawRules, Set.of("mode", "seconds", "allowChange", "reveal"), "rules");
    String mode = rawRules.containsKey("mode") ? text(rawRules.get("mode"), 16, "mode") : "manual";
    TimerMode timer =
        switch (mode) {
          case "manual" -> TimerMode.MANUAL;
          case "total" -> TimerMode.GLOBAL;
          case "question" -> TimerMode.QUESTION;
          default -> throw invalid("mode");
        };
    int seconds =
        rawRules.containsKey("seconds")
            ? integer(rawRules.get("seconds"), 1, 86400, "seconds")
            : 60;
    String reveal =
        rawRules.containsKey("reveal") ? text(rawRules.get("reveal"), 16, "reveal") : "final";
    RevealPolicy policy =
        switch (reveal) {
          case "question" -> RevealPolicy.AFTER_QUESTION;
          case "final" -> RevealPolicy.AFTER_QUIZ;
          case "never" -> RevealPolicy.NEVER;
          default -> throw invalid("reveal");
        };
    var result =
        new QuizDefinition(
            text(input.get("title"), 200, "title"),
            questions,
            new Rules(
                timer,
                timer == TimerMode.MANUAL ? null : seconds,
                !rawRules.containsKey("allowChange")
                    || bool(rawRules.get("allowChange"), "allowChange"),
                policy));
    requireReady(result);
    return new Imported(result, unknown ? List.of("UNKNOWN_FIELDS_IGNORED") : List.of());
  }

  public void requireReady(QuizDefinition definition) {
    if (definition.title().isBlank() || definition.questions().isEmpty())
      throw invalid("definition");
    var rules = definition.rules();
    if (rules.timerMode() == null
        || rules.allowChange() == null
        || rules.revealPolicy() == null
        || (rules.timerMode() != TimerMode.MANUAL && rules.seconds() == null))
      throw invalid("rules");
    for (var question : definition.questions()) {
      if (question.text().isBlank()
          || question.choiceType() == null
          || question.options().size() < 2
          || question.options().stream().anyMatch(option -> option.text().isBlank()))
        throw invalid("questions");
    }
  }

  public Map<String, Object> export(QuizDefinition definition) {
    requireReady(definition);
    var questions = new ArrayList<Map<String, Object>>();
    for (var question : definition.questions()) {
      var correct = new ArrayList<Integer>();
      for (int i = 0; i < question.options().size(); i++)
        if (question.options().get(i).correct()) correct.add(i);
      questions.add(
          Map.of(
              "text",
              question.text(),
              "multiple",
              question.choiceType() == ChoiceType.MULTIPLE,
              "options",
              question.options().stream().map(Option::text).toList(),
              "correct",
              correct));
    }
    var rules = definition.rules();
    return Map.of(
        "schemaVersion",
        1,
        "title",
        definition.title(),
        "questions",
        questions,
        "rules",
        Map.of(
            "mode",
            switch (rules.timerMode()) {
              case MANUAL -> "manual";
              case GLOBAL -> "total";
              case QUESTION -> "question";
            },
            "seconds",
            rules.timerMode() == TimerMode.MANUAL ? 60 : rules.seconds(),
            "allowChange",
            rules.allowChange(),
            "reveal",
            switch (rules.revealPolicy()) {
              case AFTER_QUESTION -> "question";
              case AFTER_QUIZ -> "final";
              case NEVER -> "never";
            }));
  }

  private static UUID id(Map<String, Object> input, boolean allow, Set<UUID> ids) {
    UUID result = UUID.randomUUID();
    if (input.containsKey("id")) {
      if (!allow || !(input.get("id") instanceof String raw)) throw invalid("id");
      try {
        result = UUID.fromString(raw);
        if (!result.toString().equalsIgnoreCase(raw)) throw invalid("id");
      } catch (IllegalArgumentException bad) {
        throw invalid("id");
      }
    }
    if (!ids.add(result)) throw invalid("id");
    return result;
  }

  private static void fields(Map<String, Object> map, Set<String> allowed, String field) {
    if (map == null || !allowed.containsAll(map.keySet())) throw invalid(field);
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> object(Object value, String field) {
    if (!(value instanceof Map<?, ?> map)
        || map.keySet().stream().anyMatch(key -> !(key instanceof String))) throw invalid(field);
    return (Map<String, Object>) map;
  }

  private static List<?> list(Object value, int maximum, String field) {
    if (!(value instanceof List<?> list) || list.size() > maximum) throw invalid(field);
    return list;
  }

  private static String optionalText(Map<String, Object> map, String field, int maximum) {
    return map.containsKey(field) ? text(map.get(field), maximum, field) : "";
  }

  private static String text(Object value, int maximum, String field) {
    if (!(value instanceof String text) || text.codePointCount(0, text.length()) > maximum)
      throw invalid(field);
    return text.strip();
  }

  private static boolean bool(Object value, String field) {
    if (!(value instanceof Boolean result)) throw invalid(field);
    return result;
  }

  private static int integer(Object value, int min, int max, String field) {
    if (!(value instanceof Number number)
        || !Double.isFinite(number.doubleValue())
        || number.doubleValue() != Math.rint(number.doubleValue())
        || number.doubleValue() < min
        || number.doubleValue() > max) throw invalid(field);
    return number.intValue();
  }

  private static <T extends Enum<T>> T enumeration(Object value, Class<T> type, String field) {
    if (!(value instanceof String text)) throw invalid(field);
    try {
      return Enum.valueOf(type, text);
    } catch (IllegalArgumentException bad) {
      throw invalid(field);
    }
  }

  private static InvalidDefinition invalid(String field) {
    return new InvalidDefinition(field);
  }
}
