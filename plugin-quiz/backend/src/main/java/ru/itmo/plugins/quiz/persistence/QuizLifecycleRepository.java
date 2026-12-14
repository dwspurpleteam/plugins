package ru.itmo.plugins.quiz.persistence;

import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Ordered aggregate cancellation and bounded retention; database cascades remain authoritative. */
@Repository
@Transactional
public class QuizLifecycleRepository {
  private final QuizRepository quizzes;
  private final QuestionRepository questions;
  private final AnswerRepository answers;
  private final ReceiptRepository receipts;
  private final ActivationRepository activations;
  private final AuditRepository audit;
  private final PostgresClock clock;

  public QuizLifecycleRepository(
      QuizRepository quizzes,
      QuestionRepository questions,
      AnswerRepository answers,
      ReceiptRepository receipts,
      ActivationRepository activations,
      AuditRepository audit,
      PostgresClock clock) {
    this.quizzes = quizzes;
    this.questions = questions;
    this.answers = answers;
    this.receipts = receipts;
    this.activations = activations;
    this.audit = audit;
    this.clock = clock;
  }

  public record Cancelled(AuditBinding binding, UUID questionId) {}

  public List<Cancelled> cancel(UUID activation, String reason) {
    var locked = quizzes.lockNonterminal(activation);
    var cancelled =
        locked.stream().map(q -> new Cancelled(audit.quiz(q.id), q.currentQuestionId)).toList();
    var now = clock.now();
    questions.cancelOpen(activation, now, reason);
    quizzes.cancel(activation, now, reason);
    return cancelled;
  }

  public void purge(UUID activation) {
    quizzes.lockAll(activation);
    questions.lockForRetention(activation);
    // Selection -> option FK forbids cascading directly through live answer keys.
    answers.purge(activation);
    receipts.purge(activation);
    quizzes.detachCurrent(activation);
    activations.purge(activation);
  }
}
