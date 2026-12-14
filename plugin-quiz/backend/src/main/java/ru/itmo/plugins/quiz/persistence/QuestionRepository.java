package ru.itmo.plugins.quiz.persistence;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

@org.springframework.transaction.annotation.Transactional
public interface QuestionRepository extends JpaRepository<QuestionEntity, UUID> {

  @Query(
      """
      select new ru.itmo.plugins.quiz.persistence.QuestionDefinitionRow(q.id, q.text, q.choiceType)
      from QuestionEntity q where q.quizId = :quizId order by q.ordinal
      """)
  List<QuestionDefinitionRow> definition(UUID quizId);

  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query("delete from QuestionEntity q where q.quizId = :quiz")
  int deleteDefinition(UUID quiz);

  @Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
  @Query(
      "select new ru.itmo.plugins.quiz.persistence.QuestionSnapshot(q.id, q.quizId, q.ordinal,"
          + " q.text, q.choiceType, q.state, q.openedAt, q.closedAt, q.deadline, q.closeReason,"
          + " q.cohortBasis, q.cohortObservedAt) from QuestionEntity q where q.id=:id and"
          + " q.quizId=:quiz")
  Optional<QuestionSnapshot> lockSnapshot(UUID id, UUID quiz);

  @Query(
      "select new ru.itmo.plugins.quiz.persistence.QuestionSnapshot(q.id, q.quizId, q.ordinal,"
          + " q.text, q.choiceType, q.state, q.openedAt, q.closedAt, q.deadline, q.closeReason,"
          + " q.cohortBasis, q.cohortObservedAt) from QuestionEntity q where q.id=:id and"
          + " q.quizId=:quiz")
  Optional<QuestionSnapshot> snapshot(UUID id, UUID quiz);

  @Query(
      "select new ru.itmo.plugins.quiz.persistence.QuestionSnapshot(q.id, q.quizId, q.ordinal,"
          + " q.text, q.choiceType, q.state, q.openedAt, q.closedAt, q.deadline, q.closeReason,"
          + " q.cohortBasis, q.cohortObservedAt) from QuestionEntity q where q.quizId=:quiz order"
          + " by q.ordinal")
  List<QuestionSnapshot> snapshots(UUID quiz);

  @Query(
      "select q.id from QuestionEntity q where q.quizId=:quiz and q.ordinal>:after order by"
          + " q.ordinal")
  List<UUID> next(UUID quiz, int after, org.springframework.data.domain.Pageable page);

  @Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
  @Query(
      "select q from QuestionEntity q where q.quizId=:quiz and q.ordinal>:after order by q.ordinal")
  List<QuestionEntity> lockNext(
      UUID quiz, int after, org.springframework.data.domain.Pageable page);

  @Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
  @Query(
      "select p.id from QuestionEntity p, QuizEntity q where p.quizId=q.id and"
          + " q.activationId=:activation order by q.id,p.ordinal")
  List<UUID> lockForRetention(UUID activation);

  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query(
      value =
          """
          update question set state='OPEN',opened_at=:opened,deadline=:deadline,
            cohort_observed_at=a.roster_observed_at,
            cohort_basis=case when not :historical and a.roster_observed_at > cast(:opened as timestamptz)-interval '10 seconds'
              then 'OBSERVED' else 'RECOVERY_LAST_KNOWN' end
          from activation a where question.id=:id and question.quiz_id=:quiz and a.id=:activation
          """,
      nativeQuery = true)
  int open(
      UUID id,
      UUID quiz,
      UUID activation,
      java.time.Instant opened,
      java.time.Instant deadline,
      boolean historical);

  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query(
      "update QuestionEntity q set"
          + " q.state='CLOSED',q.closedAt=:now,q.deadline=null,q.closeReason=:reason where"
          + " q.id=:id")
  int close(UUID id, java.time.Instant now, String reason);

  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query(
      "update QuestionEntity p set"
          + " p.state='CLOSED',p.closedAt=:now,p.deadline=null,p.closeReason=:reason where"
          + " p.state='OPEN' and p.quizId in (select q.id from QuizEntity q where"
          + " q.activationId=:activation and q.state in ('DRAFT','READY','RUNNING'))")
  int cancelOpen(UUID activation, java.time.Instant now, String reason);
}
