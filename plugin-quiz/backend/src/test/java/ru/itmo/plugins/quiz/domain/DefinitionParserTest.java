package ru.itmo.plugins.quiz.domain;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class DefinitionParserTest {
  final DefinitionParser parser = new DefinitionParser();

  Map<String, Object> portable() {
    return Map.of(
        "title",
        "Test",
        "questions",
        List.of(
            Map.of(
                "text",
                "Choose",
                "multiple",
                false,
                "options",
                List.of("A", "B"),
                "correct",
                List.of(0))));
  }

  @Test
  void importsMapsKeysAndExportsPortableWithoutInternalIds() {
    var first = parser.portable(portable());
    assertEquals(QuizDefinition.TimerMode.MANUAL, first.definition().rules().timerMode());
    assertEquals(QuizDefinition.RevealPolicy.AFTER_QUIZ, first.definition().rules().revealPolicy());
    assertTrue(first.definition().questions().getFirst().options().getFirst().correct());
    var exported = parser.export(first.definition());
    assertEquals(60, ((Map<?, ?>) exported.get("rules")).get("seconds"));
    assertEquals(exported, parser.export(parser.portable(exported).definition()));
    assertFalse(
        exported.toString().contains(first.definition().questions().getFirst().id().toString()));
    var unknown = new java.util.HashMap<>(portable());
    unknown.put("unsupported", "ignored");
    assertEquals(List.of("UNKNOWN_FIELDS_IGNORED"), parser.portable(unknown).warnings());
  }

  @Test
  void draftCanBeIncompleteButReadyCannotAndCreateIdsAreServerOwned() {
    var empty = Map.<String, Object>of("questions", List.of());
    assertEquals("", parser.authoring(empty, false, false).title());
    assertThrows(
        DefinitionParser.InvalidDefinition.class, () -> parser.authoring(empty, false, true));
    var withId =
        Map.<String, Object>of(
            "questions", List.of(Map.of("id", UUID.randomUUID().toString(), "options", List.of())));
    assertThrows(
        DefinitionParser.InvalidDefinition.class, () -> parser.authoring(withId, false, false));
    parser.authoring(withId, true, false);
    assertThrows(
        DefinitionParser.InvalidDefinition.class,
        () ->
            parser.authoring(
                Map.of("questions", List.of(), "rules", Map.of("seconds", 0)), false, false));
    assertThrows(
        DefinitionParser.InvalidDefinition.class,
        () ->
            parser.authoring(Map.of("questions", List.of(), "subjectId", "client"), false, false));
  }

  @Test
  void rejectsBadIndicesDuplicateKeysSingleMultipleKeysAndLimits() {
    for (var correct : List.of(List.of(-1), List.of(2), List.of(0, 0), List.of(0, 1))) {
      var input =
          Map.<String, Object>of(
              "title",
              "T",
              "questions",
              List.of(
                  Map.of(
                      "text",
                      "Q",
                      "multiple",
                      false,
                      "options",
                      List.of("A", "B"),
                      "correct",
                      correct)));
      assertThrows(DefinitionParser.InvalidDefinition.class, () -> parser.portable(input));
    }
    for (Object bad : List.of("", " ", "x".repeat(201))) {
      var input = new java.util.HashMap<>(portable());
      input.put("title", bad);
      assertThrows(DefinitionParser.InvalidDefinition.class, () -> parser.portable(input));
    }
    var oversize = new java.util.HashMap<>(portable());
    oversize.put("unknown", "x".repeat(1048576));
    assertThrows(DefinitionParser.InvalidDefinition.class, () -> parser.portable(oversize));
    var noKey =
        Map.<String, Object>of(
            "title",
            "T",
            "questions",
            List.of(Map.of("text", "Q", "multiple", true, "options", List.of("A", "B"))));
    assertTrue(
        parser.portable(noKey).definition().questions().getFirst().options().stream()
            .noneMatch(QuizDefinition.Option::correct));
    var unsupported = new java.util.HashMap<>(portable());
    unsupported.put("schemaVersion", 2);
    assertThrows(DefinitionParser.InvalidDefinition.class, () -> parser.portable(unsupported));
  }
}
