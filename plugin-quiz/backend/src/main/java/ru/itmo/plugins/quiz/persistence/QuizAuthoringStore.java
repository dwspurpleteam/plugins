package ru.itmo.plugins.quiz.persistence;

import jakarta.persistence.EntityManager;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import ru.itmo.plugins.quiz.application.QuizFailure;
import ru.itmo.plugins.quiz.domain.QuizDefinition;

@Repository
@Transactional
public class QuizAuthoringStore {
  private final QuizRepository quizzes;
  private final QuestionRepository questions;
  private final OptionRepository options;
  private final QuizTemplateRepository templates;
  private final EntityManager entities;

  public QuizAuthoringStore(
      QuizRepository quizzes,
      QuestionRepository questions,
      OptionRepository options,
      QuizTemplateRepository templates,
      EntityManager entities) {
    this.quizzes = quizzes;
    this.questions = questions;
    this.options = options;
    this.templates = templates;
    this.entities = entities;
  }

  public boolean exists(UUID activation) {
    return quizzes.countByActivationIdAndStateIn(activation, List.of("DRAFT", "READY", "RUNNING"))
        > 0;
  }

  public QuizTemplateEntity template(UUID id, String room) {
    return templates.lock(id, room).orElse(null);
  }

  public void create(UUID id, UUID activation, String state, UUID template, Long version) {
    var entity = new QuizEntity();
    entity.id = id;
    entity.activationId = activation;
    entity.state = state;
    entity.sourceTemplateId = template;
    entity.sourceTemplateVersion = version;
    // Assigned identifiers: persist avoids an existence SELECT for each new aggregate row.
    quizzes.saveAndFlush(entity);
    entities.clear();
  }

  public Map<UUID, Set<UUID>> ownership(UUID quiz) {
    var result = new HashMap<UUID, Set<UUID>>();
    for (var question : questions.definition(quiz)) result.put(question.id(), new HashSet<>());
    for (var option : options.definition(quiz)) result.get(option.questionId()).add(option.id());
    entities.clear();
    return result;
  }

  public void replace(UUID id, QuizDefinition definition) {
    var quiz = quizzes.findById(id).orElseThrow();
    var rules = definition.rules();
    quiz.title = definition.title();
    quiz.timerMode = rules.timerMode() == null ? null : rules.timerMode().name();
    quiz.seconds = rules.seconds();
    quiz.allowChange = rules.allowChange();
    quiz.reveal = rules.revealPolicy() == null ? null : rules.revealPolicy().name();
    quizzes.flush();
    // Delete first, including database cascades, before reusing identifiers and ordinal keys.
    questions.deleteDefinition(id);
    int ordinal = 0;
    for (var question : definition.questions()) {
      var entity = new QuestionEntity();
      entity.id = question.id();
      entity.quizId = id;
      entity.ordinal = ordinal++;
      entity.text = question.text();
      entity.choiceType = question.choiceType() == null ? null : question.choiceType().name();
      questions.save(entity);
      int position = 0;
      for (var option : question.options()) {
        var item = new OptionEntity();
        item.id = option.id();
        item.questionId = question.id();
        item.ordinal = position++;
        item.text = option.text();
        item.correct = option.correct();
        options.save(item);
      }
      // Scalar foreign keys require the parent INSERT before option INSERTs.
      entities.flush();
      entities.clear();
    }
  }

  public void advanceVersion(UUID id, boolean ready) {
    var entity = quizzes.findById(id).orElseThrow();
    if (ready) entity.state = "READY";
    entity.controlVersion++;
    entity.stateVersion++;
    quizzes.flush();
    entities.clear();
  }

  public QuizDefinition definition(Map<String, Object> row) {
    UUID id = (UUID) row.get("id");
    var grouped = new HashMap<UUID, ArrayList<QuizDefinition.Option>>();
    for (var item : options.definition(id))
      grouped
          .computeIfAbsent(item.questionId(), ignored -> new ArrayList<>())
          .add(new QuizDefinition.Option(item.id(), item.text(), item.correct()));
    var items =
        questions.definition(id).stream()
            .map(
                q ->
                    new QuizDefinition.Question(
                        q.id(),
                        q.text(),
                        q.choiceType() == null
                            ? null
                            : QuizDefinition.ChoiceType.valueOf(q.choiceType()),
                        grouped.getOrDefault(q.id(), new ArrayList<>())))
            .toList();
    entities.clear();
    return new QuizDefinition(
        (String) row.get("title"),
        items,
        new QuizDefinition.Rules(
            row.get("timer_mode") == null
                ? null
                : QuizDefinition.TimerMode.valueOf((String) row.get("timer_mode")),
            (Integer) row.get("seconds"),
            (Boolean) row.get("allow_change"),
            row.get("reveal") == null
                ? null
                : QuizDefinition.RevealPolicy.valueOf((String) row.get("reveal"))));
  }

  public Map<String, Object> quiz(UUID id, UUID activation, boolean lock) {
    var entity =
        (lock ? quizzes.lock(id, activation) : quizzes.findByIdAndActivationId(id, activation))
            .orElseThrow(() -> new QuizFailure(404, "QUIZ_NOT_FOUND"));
    var row = new HashMap<String, Object>();
    row.put("id", entity.id);
    row.put("activation_id", entity.activationId);
    row.put("state", entity.state);
    row.put("title", entity.title);
    row.put("timer_mode", entity.timerMode);
    row.put("seconds", entity.seconds);
    row.put("allow_change", entity.allowChange);
    row.put("reveal", entity.reveal);
    row.put("control_version", entity.controlVersion);
    row.put("state_version", entity.stateVersion);
    row.put("current_question_id", entity.currentQuestionId);
    row.put(
        "quiz_deadline", entity.quizDeadline == null ? null : Timestamp.from(entity.quizDeadline));
    entities.clear();
    return row;
  }
}
