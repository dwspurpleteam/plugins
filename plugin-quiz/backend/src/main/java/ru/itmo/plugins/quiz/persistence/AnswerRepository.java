package ru.itmo.plugins.quiz.persistence;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

@Transactional
public interface AnswerRepository extends JpaRepository<AnswerEntity, AnswerId> {
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query(
      "select new ru.itmo.plugins.quiz.persistence.AnswerView(a.questionId,a.revision,a.acceptedAt)"
          + " from AnswerEntity a where a.questionId=:question and a.subjectId=:subject")
  Optional<AnswerView> lock(UUID question, String subject);

  @Query(
      "select new ru.itmo.plugins.quiz.persistence.OwnAnswerSelection("
          + "a.questionId,a.revision,a.acceptedAt,s.optionId) from AnswerEntity a"
          + " join QuestionEntity q on a.questionId=q.id left join SelectionEntity s"
          + " on s.questionId=a.questionId and s.subjectId=a.subjectId"
          + " where q.quizId=:quiz and a.subjectId=:subject order by a.questionId,s.optionId")
  List<OwnAnswerSelection> own(UUID quiz, String subject);

  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query(
      "update AnswerEntity a set a.revision=a.revision+1,a.acceptedAt=:now where"
          + " a.questionId=:question and a.subjectId=:subject and a.revision=:expected")
  int replace(UUID question, String subject, long expected, Instant now);

  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query(
      "delete from AnswerEntity a where a.questionId in (select p.id from QuestionEntity"
          + " p,QuizEntity q where p.quizId=q.id and q.activationId=:activation)")
  int purge(UUID activation);
}
