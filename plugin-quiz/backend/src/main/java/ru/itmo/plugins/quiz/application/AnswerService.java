package ru.itmo.plugins.quiz.application;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import ru.itmo.plugins.quiz.persistence.AnswerEntity;
import ru.itmo.plugins.quiz.persistence.AnswerRepository;
import ru.itmo.plugins.quiz.persistence.CohortRepository;
import ru.itmo.plugins.quiz.persistence.OptionRepository;
import ru.itmo.plugins.quiz.persistence.QuestionRepository;
import ru.itmo.plugins.quiz.persistence.QuizRepository;
import ru.itmo.plugins.quiz.persistence.SelectionEntity;
import ru.itmo.plugins.quiz.persistence.SelectionRepository;
import ru.itmo.plugins.quiz.platform.LaunchPrincipal;

public final class AnswerService {
  private final QuestionRepository questions;
  private final OptionRepository optionRepository;
  private final AnswerRepository answers;
  private final SelectionRepository selections;
  private final CohortRepository cohorts;
  private final QuizRepository runs;
  private final CommandReceiptStore receipts;
  private final QuizAuthoringService quizzes;
  private final QuizTimers timers;

  public AnswerService(
      QuestionRepository questions,
      OptionRepository optionRepository,
      AnswerRepository answers,
      SelectionRepository selections,
      CohortRepository cohorts,
      QuizRepository runs,
      CommandReceiptStore receipts,
      QuizAuthoringService quizzes,
      QuizTimers timers) {
    this.questions = questions;
    this.optionRepository = optionRepository;
    this.answers = answers;
    this.selections = selections;
    this.cohorts = cohorts;
    this.runs = runs;
    this.receipts = receipts;
    this.quizzes = quizzes;
    this.timers = timers;
  }

  public Map<String, Object> answer(LaunchPrincipal principal, Map<String, Object> input) {
    CommandReceiptStore.require(principal, "quiz:answer");
    QuizAuthoringService.fields(
        input, Set.of("requestId", "quizId", "questionId", "optionIds", "expectedAnswerRevision"));
    UUID request = QuizAuthoringService.uuid(input.get("requestId")),
        quiz = QuizAuthoringService.uuid(input.get("quizId")),
        question = QuizAuthoringService.uuid(input.get("questionId"));
    long expected = QuizAuthoringService.version(input.get("expectedAnswerRevision"));
    if (!(input.get("optionIds") instanceof List<?> values)
        || values.isEmpty()
        || values.size() > 100) throw new QuizFailure(422, "INVALID_SELECTION");
    var options = values.stream().map(QuizAuthoringService::uuid).sorted().toList();
    if (Set.copyOf(options).size() != options.size())
      throw new QuizFailure(422, "INVALID_SELECTION");
    var payload = new java.util.HashMap<>(input);
    payload.put("optionIds", options.stream().map(UUID::toString).toList());
    return receipts.execute(
        principal,
        request,
        "ANSWER:" + quiz,
        payload,
        () -> {
          var lockedQuiz = quizzes.quiz(principal, quiz, true);
          var decision = timers.advanceQuizLocked(principal.activationId(), quiz, lockedQuiz);
          var row = decision.quiz();
          if (!"RUNNING".equals(row.get("state")))
            return CommandReceiptStore.Outcome.rejected("QUIZ_NOT_RUNNING");
          if (!question.equals(row.get("current_question_id"))) {
            var previousQuestion = questions.snapshot(question, quiz).orElse(null);
            return CommandReceiptStore.Outcome.rejected(
                previousQuestion != null && "CLOSED".equals(previousQuestion.state())
                    ? "QUESTION_CLOSED"
                    : "QUESTION_MISMATCH");
          }
          var questionRow = decision.question();
          var now = decision.time();
          if (!"OPEN".equals(questionRow.get("state"))
              || (questionRow.get("deadline") instanceof java.time.Instant deadline
                  && !now.isBefore(deadline)))
            return CommandReceiptStore.Outcome.rejected("QUESTION_CLOSED");
          if ("SINGLE".equals(questionRow.get("choice_type")) && options.size() != 1)
            return new CommandReceiptStore.Outcome(422, "INVALID_SELECTION", Map.of());
          var allowed = optionRepository.ids(question);
          if (!allowed.containsAll(options))
            return new CommandReceiptStore.Outcome(422, "INVALID_SELECTION", Map.of());
          var previous = answers.lock(question, principal.subjectId()).orElse(null);
          long revision = previous == null ? 0 : previous.revision();
          if (revision != expected)
            return CommandReceiptStore.Outcome.rejected("ANSWER_REVISION_CONFLICT");
          if (revision > 0 && !Boolean.TRUE.equals(row.get("allow_change")))
            return CommandReceiptStore.Outcome.rejected("ANSWER_LOCKED");
          // A fresh successful Meet verification can admit this identified subject before the next
          // roster poll.
          cohorts.admit(question, principal.subjectId(), now);
          long next = revision + 1;
          if (previous == null) {
            var answer = new AnswerEntity();
            answer.questionId = question;
            answer.subjectId = principal.subjectId();
            answer.revision = next;
            answer.acceptedAt = now;
            answers.save(answer);
          } else if (answers.replace(question, principal.subjectId(), revision, now) != 1) {
            throw new org.springframework.orm.ObjectOptimisticLockingFailureException(
                AnswerEntity.class,
                new ru.itmo.plugins.quiz.persistence.AnswerId(question, principal.subjectId()));
          }
          // A new parent cannot have selections: the existing FK enforces this invariant.
          if (previous != null) selections.remove(question, principal.subjectId());
          var selected =
              options.stream()
                  .map(
                      option -> {
                        var selection = new SelectionEntity();
                        selection.questionId = question;
                        selection.subjectId = principal.subjectId();
                        selection.optionId = option;
                        return selection;
                      })
                  .toList();
          selections.saveAll(selected);
          // This modifying repository method explicitly flushes the answer and selections before
          // updating the quiz version. Preserve their SQL order without a full flush per INSERT.
          runs.answerChanged(quiz);
          return CommandReceiptStore.Outcome.success(
              Map.of(
                  "requestId",
                  request.toString(),
                  "questionId",
                  question.toString(),
                  "acceptedOptionIds",
                  options.stream().map(UUID::toString).toList(),
                  "answerRevision",
                  next,
                  "acceptedAt",
                  now.toString(),
                  "viewVersion",
                  Map.of("controlVersion", row.get("control_version"), "answerRevision", next)));
        });
  }
}
