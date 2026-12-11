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
    public QuizCommandService(JdbcTemplate jdbc, CommandReceiptStore receipts, QuizAuthoringService quizzes) {
        this.jdbc = jdbc; this.receipts = receipts; this.quizzes = quizzes;
    }
    public Map<String, Object> command(LaunchPrincipal principal, Map<String, Object> input) {
        CommandReceiptStore.require(principal, "quiz:manage");
        QuizAuthoringService.fields(input, Set.of("requestId", "quizId", "type", "questionId", "expectedControlVersion"));
        UUID request = QuizAuthoringService.uuid(input.get("requestId")), quiz = QuizAuthoringService.uuid(input.get("quizId"));
        long version = QuizAuthoringService.version(input.get("expectedControlVersion"));
        if (!(input.get("type") instanceof String type) || !Set.of("START", "CLOSE_QUESTION", "NEXT_QUESTION", "FINISH").contains(type)) throw new QuizFailure(422, "INVALID_COMMAND");
        UUID expectedQuestion = input.containsKey("questionId") ? QuizAuthoringService.uuid(input.get("questionId")) : null;
        return receipts.execute(principal, request, "COMMAND:" + quiz, input, () -> {
            var row = quizzes.quiz(principal, quiz, true);
            if (((Number) row.get("control_version")).longValue() != version) return CommandReceiptStore.Outcome.rejected("CONTROL_VERSION_CONFLICT");
            UUID current = (UUID) row.get("current_question_id");
            if (expectedQuestion != null && !expectedQuestion.equals(current)) return CommandReceiptStore.Outcome.rejected("QUESTION_MISMATCH");
            var now = jdbc.queryForObject("SELECT clock_timestamp()", java.sql.Timestamp.class);
            if ("START".equals(type)) {
                if (!"READY".equals(row.get("state"))) return CommandReceiptStore.Outcome.rejected("QUIZ_NOT_READY");
                if (!"MANUAL".equals(row.get("timer_mode"))) return CommandReceiptStore.Outcome.rejected("TIMER_MODE_NOT_AVAILABLE");
                new DefinitionParser().requireReady(quizzes.load(row));
                UUID first = jdbc.queryForObject("SELECT id FROM question WHERE quiz_id=? ORDER BY ordinal LIMIT 1", UUID.class, quiz);
                jdbc.update("UPDATE quiz SET state='RUNNING',started_at=? WHERE id=?", now, quiz);
                open(quiz, first, now, principal.activationId());
            } else {
                if (!"RUNNING".equals(row.get("state")) || current == null) return CommandReceiptStore.Outcome.rejected("QUIZ_NOT_RUNNING");
                var question = jdbc.queryForMap("SELECT state,ordinal FROM question WHERE id=? AND quiz_id=? FOR UPDATE", current, quiz);
                if ("CLOSE_QUESTION".equals(type)) {
                    if (!"OPEN".equals(question.get("state"))) return CommandReceiptStore.Outcome.rejected("QUESTION_NOT_OPEN");
                    close(current, now, "MODERATOR");
                } else if ("NEXT_QUESTION".equals(type)) {
                    if (!"CLOSED".equals(question.get("state"))) return CommandReceiptStore.Outcome.rejected("QUESTION_NOT_CLOSED");
                    var next = jdbc.queryForList("SELECT id FROM question WHERE quiz_id=? AND ordinal>? ORDER BY ordinal LIMIT 1", quiz, question.get("ordinal"));
                    if (next.isEmpty()) finish(quiz, now, "QUESTIONS_EXHAUSTED");
                    else open(quiz, (UUID) next.getFirst().get("id"), now, principal.activationId());
                } else {
                    if ("OPEN".equals(question.get("state"))) close(current, now, "QUIZ_FINISHED");
                    finish(quiz, now, "FINISH");
                }
            }
            jdbc.update("UPDATE quiz SET control_version=control_version+1,state_version=state_version+1 WHERE id=?", quiz);
            return CommandReceiptStore.Outcome.success(QuizAuthoringService.ack(request, quizzes.quiz(principal, quiz, true)));
        });
    }
    private void open(UUID quiz, UUID question, java.sql.Timestamp now, UUID activation) {
        jdbc.update("""
            UPDATE question SET state='OPEN',opened_at=?,cohort_observed_at=a.roster_observed_at,
                cohort_basis=CASE WHEN a.roster_observed_at > ?::timestamptz-interval '10 seconds' THEN 'OBSERVED' ELSE 'RECOVERY_LAST_KNOWN' END
            FROM activation a WHERE question.id=? AND question.quiz_id=? AND a.id=?
            """, now, now, question, quiz, activation);
        jdbc.update("UPDATE quiz SET current_question_id=? WHERE id=?", question, quiz);
        jdbc.update("""
            INSERT INTO question_participant(question_id,subject_id,admitted_at)
            SELECT ?,subject_id,? FROM activation_member WHERE activation_id=? AND present=true
            ON CONFLICT DO NOTHING
            """, question, now, activation);
    }
    private void close(UUID question, java.sql.Timestamp now, String reason) {
        jdbc.update("UPDATE question SET state='CLOSED',closed_at=?,deadline=NULL,close_reason=? WHERE id=?", now, reason, question);
    }
    private void finish(UUID quiz, java.sql.Timestamp now, String reason) {
        jdbc.update("UPDATE quiz SET state='COMPLETED',completed_at=?,quiz_deadline=NULL,end_reason=? WHERE id=?", now, reason, quiz);
    }
}
