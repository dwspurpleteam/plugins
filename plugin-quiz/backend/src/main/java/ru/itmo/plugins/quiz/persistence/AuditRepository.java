package ru.itmo.plugins.quiz.persistence;

import java.util.UUID;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

public interface AuditRepository extends Repository<QuizEntity, UUID> {
  @Query(
      "select new ru.itmo.plugins.quiz.persistence.AuditBinding(a.id,a.callId,q.id) from QuizEntity"
          + " q,ActivationEntity a where q.activationId=a.id and q.id=:quiz")
  AuditBinding quiz(UUID quiz);

  @Query(
      "select new ru.itmo.plugins.quiz.persistence.AuditBinding(a.id,a.callId,q.id) from"
          + " QuestionEntity p,QuizEntity q,ActivationEntity a where p.quizId=q.id and"
          + " q.activationId=a.id and p.id=:question")
  AuditBinding question(UUID question);
}
