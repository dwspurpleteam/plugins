package ru.itmo.plugins.quiz.application;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import ru.itmo.plugins.quiz.domain.DefinitionParser;
import ru.itmo.plugins.quiz.persistence.ActivationRepository;
import ru.itmo.plugins.quiz.persistence.QuestionRepository;
import ru.itmo.plugins.quiz.persistence.QuizRepository;
import ru.itmo.plugins.quiz.platform.LaunchPrincipal;

public final class QuizCommandService {
  private final ActivationRepository activations;
  private final QuizRepository runs;
  private final QuestionRepository questions;
  private final CommandReceiptStore receipts;
  private final QuizAuthoringService quizzes;
  private final QuizTimers timers;

  public QuizCommandService(
      ActivationRepository activations,
      QuizRepository runs,
      QuestionRepository questions,
      CommandReceiptStore receipts,
      QuizAuthoringService quizzes,
      QuizTimers timers) {
    this.activations = activations;
    this.runs = runs;
    this.questions = questions;
    this.receipts = receipts;
    this.quizzes = quizzes;
    this.timers = timers;
  }

  public Map<String, Object> command(LaunchPrincipal principal, Map<String, Object> input) {
    CommandReceiptStore.require(principal, "quiz:manage");
    QuizAuthoringService.fields(
        input, Set.of("requestId", "quizId", "type", "questionId", "expectedControlVersion"));
    UUID request = QuizAuthoringService.uuid(input.get("requestId")),
        quiz = QuizAuthoringService.uuid(input.get("quizId"));
    long version = QuizAuthoringService.version(input.get("expectedControlVersion"));
    if (!(input.get("type") instanceof String type)
        || !Set.of("START", "CLOSE_QUESTION", "NEXT_QUESTION", "FINISH").contains(type))
      throw new QuizFailure(422, "INVALID_COMMAND");
    UUID expectedQuestion =
        input.containsKey("questionId") ? QuizAuthoringService.uuid(input.get("questionId")) : null;
    return receipts.execute(
        principal,
        request,
        "COMMAND:" + quiz,
        input,
        () -> {
          var lockedQuiz = quizzes.quiz(principal, quiz, true);
          var decision = timers.advanceQuizLocked(principal.activationId(), quiz, lockedQuiz);
          var row = decision.quiz();
          if (((Number) row.get("control_version")).longValue() != version)
            return CommandReceiptStore.Outcome.rejected("CONTROL_VERSION_CONFLICT");
          UUID current = (UUID) row.get("current_question_id");
          if (expectedQuestion != null && !expectedQuestion.equals(current))
            return CommandReceiptStore.Outcome.rejected("QUESTION_MISMATCH");
          var now = decision.time();
          if ("START".equals(type)) {
            if (!"READY".equals(row.get("state")))
              return CommandReceiptStore.Outcome.rejected("QUIZ_NOT_READY");
            if (!"CONNECTED".equals(activations.sdkStatus(principal.activationId())))
              return new CommandReceiptStore.Outcome(503, "SDK_UNAVAILABLE", Map.of());
            new DefinitionParser().requireReady(quizzes.load(row));
            UUID first =
                questions
                    .next(quiz, -1, org.springframework.data.domain.PageRequest.of(0, 1))
                    .getFirst();
            runs.start(
                quiz,
                now,
                "GLOBAL".equals(row.get("timer_mode"))
                    ? now.plusSeconds(((Number) row.get("seconds")).intValue())
                    : null);
            timers.open(
                principal.activationId(),
                quiz,
                first,
                now,
                (String) row.get("timer_mode"),
                (Integer) row.get("seconds"),
                false);
          } else {
            if (!"RUNNING".equals(row.get("state")) || current == null)
              return CommandReceiptStore.Outcome.rejected("QUIZ_NOT_RUNNING");
            var question = questions.lock(current, quiz).orElseThrow().snapshot().row();
            if ("CLOSE_QUESTION".equals(type)) {
              if (!"OPEN".equals(question.get("state")))
                return CommandReceiptStore.Outcome.rejected("QUESTION_NOT_OPEN");
              timers.close(current, now, "MODERATOR");
            } else if ("NEXT_QUESTION".equals(type)) {
              if (!"CLOSED".equals(question.get("state")))
                return CommandReceiptStore.Outcome.rejected("QUESTION_NOT_CLOSED");
              var next =
                  questions.next(
                      quiz,
                      ((Number) question.get("ordinal")).intValue(),
                      org.springframework.data.domain.PageRequest.of(0, 1));
              if (next.isEmpty()) timers.finish(quiz, now, "QUESTIONS_EXHAUSTED");
              else
                timers.open(
                    principal.activationId(),
                    quiz,
                    next.getFirst(),
                    now,
                    (String) row.get("timer_mode"),
                    (Integer) row.get("seconds"),
                    false);
            } else {
              if ("OPEN".equals(question.get("state"))) timers.close(current, now, "QUIZ_FINISHED");
              timers.finish(quiz, now, "FINISH");
            }
          }
          runs.bump(quiz);
          return CommandReceiptStore.Outcome.success(
              QuizAuthoringService.ack(request, quizzes.quiz(principal, quiz, true)));
        });
  }
}
