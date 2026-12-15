package ru.itmo.plugins.quiz.domain;

import java.util.List;
import java.util.UUID;

/** Authoring/domain data includes keys: never serialize this type into participant projections. */
public record QuizDefinition(String title, List<Question> questions, Rules rules) {
  public enum ChoiceType {
    SINGLE,
    MULTIPLE
  }

  public enum TimerMode {
    MANUAL,
    GLOBAL,
    QUESTION
  }

  public enum RevealPolicy {
    AFTER_QUESTION,
    AFTER_QUIZ,
    NEVER
  }

  public record Rules(
      TimerMode timerMode, Integer seconds, Boolean allowChange, RevealPolicy revealPolicy) {}

  public record Option(UUID id, String text, boolean correct) {}

  public record Question(UUID id, String text, ChoiceType choiceType, List<Option> options) {
    public Question {
      options = List.copyOf(options);
    }
  }

  public QuizDefinition {
    questions = List.copyOf(questions);
  }
}
