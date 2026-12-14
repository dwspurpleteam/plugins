package ru.itmo.plugins.quiz.application;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import ru.itmo.plugins.quiz.domain.DefinitionParser;
import ru.itmo.plugins.quiz.platform.LaunchPrincipal;

public final class QuizCommandService {
  private final JdbcTemplate jdbc;
  private final CommandReceiptStore receipts;
  private final QuizAuthoringService quizzes;
  private final QuizTimers timers;

  public QuizCommandService(
      JdbcTemplate jdbc,
      CommandReceiptStore receipts,
      QuizAuthoringService quizzes,
      QuizTimers timers) {
    this.jdbc = jdbc;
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
          quizzes.quiz(principal, quiz, true);
          var decision = timers.advanceLocked(principal.activationId(), quiz);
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
            if (!"CONNECTED"
                .equals(
                    jdbc.queryForObject(
                        "SELECT sdk_status FROM activation WHERE id=?",
                        String.class,
                        principal.activationId())))
              return new CommandReceiptStore.Outcome(503, "SDK_UNAVAILABLE", Map.of());
            new DefinitionParser().requireReady(quizzes.load(row));
            UUID first =
                jdbc.queryForObject(
                    "SELECT id FROM question WHERE quiz_id=? ORDER BY ordinal LIMIT 1",
                    UUID.class,
                    quiz);
            jdbc.update(
                "UPDATE quiz SET state='RUNNING',started_at=?,quiz_deadline=? WHERE id=?",
                java.sql.Timestamp.from(now),
                "GLOBAL".equals(row.get("timer_mode"))
                    ? java.sql.Timestamp.from(
                        now.plusSeconds(((Number) row.get("seconds")).intValue()))
                    : null,
                quiz);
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
            var question =
                jdbc.queryForMap(
                    "SELECT state,ordinal FROM question WHERE id=? AND quiz_id=? FOR UPDATE",
                    current,
                    quiz);
            if ("CLOSE_QUESTION".equals(type)) {
              if (!"OPEN".equals(question.get("state")))
                return CommandReceiptStore.Outcome.rejected("QUESTION_NOT_OPEN");
              timers.close(current, now, "MODERATOR");
            } else if ("NEXT_QUESTION".equals(type)) {
              if (!"CLOSED".equals(question.get("state")))
                return CommandReceiptStore.Outcome.rejected("QUESTION_NOT_CLOSED");
              var next =
                  jdbc.queryForList(
                      "SELECT id FROM question WHERE quiz_id=? AND ordinal>? ORDER BY ordinal LIMIT 1",
                      quiz,
                      question.get("ordinal"));
              if (next.isEmpty()) timers.finish(quiz, now, "QUESTIONS_EXHAUSTED");
              else
                timers.open(
                    principal.activationId(),
                    quiz,
                    (UUID) next.getFirst().get("id"),
                    now,
                    (String) row.get("timer_mode"),
                    (Integer) row.get("seconds"),
                    false);
            } else {
              if ("OPEN".equals(question.get("state"))) timers.close(current, now, "QUIZ_FINISHED");
              timers.finish(quiz, now, "FINISH");
            }
          }
          jdbc.update(
              "UPDATE quiz SET control_version=control_version+1,state_version=state_version+1 WHERE id=?",
              quiz);
          return CommandReceiptStore.Outcome.success(
              QuizAuthoringService.ack(request, quizzes.quiz(principal, quiz, true)));
        });
  }
}
