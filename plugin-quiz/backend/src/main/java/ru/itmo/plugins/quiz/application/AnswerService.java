package ru.itmo.plugins.quiz.application;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import ru.itmo.plugins.quiz.platform.LaunchPrincipal;

public final class AnswerService {
  private final JdbcTemplate jdbc;
  private final CommandReceiptStore receipts;
  private final QuizAuthoringService quizzes;
  private final QuizTimers timers;

  public AnswerService(
      JdbcTemplate jdbc,
      CommandReceiptStore receipts,
      QuizAuthoringService quizzes,
      QuizTimers timers) {
    this.jdbc = jdbc;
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
          quizzes.quiz(principal, quiz, true);
          var decision = timers.advanceLocked(principal.activationId(), quiz);
          var row = decision.quiz();
          if (!"RUNNING".equals(row.get("state")))
            return CommandReceiptStore.Outcome.rejected("QUIZ_NOT_RUNNING");
          if (!question.equals(row.get("current_question_id"))) {
            var previousQuestion =
                jdbc.queryForList(
                    "SELECT state FROM question WHERE id=? AND quiz_id=?", question, quiz);
            return CommandReceiptStore.Outcome.rejected(
                !previousQuestion.isEmpty()
                        && "CLOSED".equals(previousQuestion.getFirst().get("state"))
                    ? "QUESTION_CLOSED"
                    : "QUESTION_MISMATCH");
          }
          var questionRow =
              jdbc.queryForMap(
                  "SELECT state,choice_type,deadline FROM question WHERE id=? AND quiz_id=? FOR UPDATE",
                  question,
                  quiz);
          var now = java.sql.Timestamp.from(decision.time());
          if (!"OPEN".equals(questionRow.get("state"))
              || (questionRow.get("deadline") instanceof java.sql.Timestamp deadline
                  && !now.before(deadline)))
            return CommandReceiptStore.Outcome.rejected("QUESTION_CLOSED");
          if ("SINGLE".equals(questionRow.get("choice_type")) && options.size() != 1)
            return new CommandReceiptStore.Outcome(422, "INVALID_SELECTION", Map.of());
          var allowed =
              jdbc.queryForList(
                  "SELECT id FROM question_option WHERE question_id=?", UUID.class, question);
          if (!allowed.containsAll(options))
            return new CommandReceiptStore.Outcome(422, "INVALID_SELECTION", Map.of());
          var previous =
              jdbc.queryForList(
                  "SELECT revision FROM answer WHERE question_id=? AND subject_id=? FOR UPDATE",
                  question,
                  principal.subjectId());
          long revision =
              previous.isEmpty() ? 0 : ((Number) previous.getFirst().get("revision")).longValue();
          if (revision != expected)
            return CommandReceiptStore.Outcome.rejected("ANSWER_REVISION_CONFLICT");
          if (revision > 0 && !Boolean.TRUE.equals(row.get("allow_change")))
            return CommandReceiptStore.Outcome.rejected("ANSWER_LOCKED");
            // A fresh successful Meet verification can admit this identified subject before the next roster poll.
            jdbc.update(
              "INSERT INTO question_participant(question_id,subject_id,admitted_at) VALUES (?,?,?) ON CONFLICT DO NOTHING",
              question,
              principal.subjectId(),
              now);
          long next = revision + 1;
          jdbc.update(
              """
                INSERT INTO answer(question_id,subject_id,revision,accepted_at) VALUES (?,?,?,?)
                ON CONFLICT(question_id,subject_id) DO UPDATE SET revision=EXCLUDED.revision,accepted_at=EXCLUDED.accepted_at
                """,
              question,
              principal.subjectId(),
              next,
              now);
          jdbc.update(
              "DELETE FROM answer_selection WHERE question_id=? AND subject_id=?",
              question,
              principal.subjectId());
          for (UUID option : options)
            jdbc.update(
                "INSERT INTO answer_selection(question_id,subject_id,option_id) VALUES (?,?,?)",
                question,
                principal.subjectId(),
                option);
          jdbc.update("UPDATE quiz SET state_version=state_version+1 WHERE id=?", quiz);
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
                  now.toInstant().toString(),
                  "viewVersion",
                  Map.of("controlVersion", row.get("control_version"), "answerRevision", next)));
        });
  }
}
