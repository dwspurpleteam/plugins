package ru.itmo.plugins.quiz.persistence;

import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

@org.springframework.transaction.annotation.Transactional
public interface QuizRepository extends JpaRepository<QuizEntity, UUID> {
  long countByActivationIdAndStateIn(UUID activationId, Collection<String> states);

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query(
      "select new ru.itmo.plugins.quiz.persistence.QuizSnapshot(q.id, q.activationId, q.title,"
          + " q.state, q.currentQuestionId, q.timerMode, q.seconds, q.allowChange, q.reveal,"
          + " q.quizDeadline, q.controlVersion, q.stateVersion, q.endReason) from QuizEntity q"
          + " where q.id=:id and q.activationId=:activation")
  Optional<QuizSnapshot> lockSnapshot(UUID id, UUID activation);

  @Query(
      "select new ru.itmo.plugins.quiz.persistence.QuizSnapshot(q.id, q.activationId, q.title,"
          + " q.state, q.currentQuestionId, q.timerMode, q.seconds, q.allowChange, q.reveal,"
          + " q.quizDeadline, q.controlVersion, q.stateVersion, q.endReason) from QuizEntity q"
          + " where q.id=:id and q.activationId=:activation")
  Optional<QuizSnapshot> snapshot(UUID id, UUID activation);

  @Query(
      "select new ru.itmo.plugins.quiz.persistence.QuizSnapshot(q.id, q.activationId, q.title,"
          + " q.state, q.currentQuestionId, q.timerMode, q.seconds, q.allowChange, q.reveal,"
          + " q.quizDeadline, q.controlVersion, q.stateVersion, q.endReason) from QuizEntity q"
          + " where q.activationId=:activation order by q.createdAt desc,q.id desc")
  List<QuizSnapshot> latest(UUID activation, org.springframework.data.domain.Pageable page);

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query(
      "select new"
          + " ru.itmo.plugins.quiz.persistence.QuizSnapshot(q.id,q.activationId,q.title,q.state,q.currentQuestionId,q.timerMode,q.seconds,q.allowChange,q.reveal,q.quizDeadline,q.controlVersion,q.stateVersion,q.endReason)"
          + " from QuizEntity q where q.activationId=:activation and q.state='RUNNING' order by"
          + " q.id")
  List<QuizSnapshot> lockRunningSnapshots(UUID activation);

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query(
      "select q from QuizEntity q where q.activationId=:activation and q.state in"
          + " ('DRAFT','READY','RUNNING') order by q.id")
  List<QuizEntity> lockNonterminal(UUID activation);

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select q.id from QuizEntity q where q.activationId=:activation order by q.id")
  List<UUID> lockAll(UUID activation);

  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query(
      "update QuizEntity q set q.state='RUNNING',q.startedAt=:now,q.quizDeadline=:deadline where"
          + " q.id=:id")
  int start(UUID id, java.time.Instant now, java.time.Instant deadline);

  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query("update QuizEntity q set q.currentQuestionId=:question where q.id=:id")
  int current(UUID id, UUID question);

  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query(
      "update QuizEntity q set"
          + " q.state='COMPLETED',q.completedAt=:now,q.quizDeadline=null,q.endReason=:reason where"
          + " q.id=:id")
  int finish(UUID id, java.time.Instant now, String reason);

  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query(
      "update QuizEntity q set q.controlVersion=q.controlVersion+1,q.stateVersion=q.stateVersion+1"
          + " where q.id=:id")
  int bump(UUID id);

  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query("update QuizEntity q set q.stateVersion=q.stateVersion+1 where q.id=:id")
  int answerChanged(UUID id);

  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query(
      "update QuizEntity q set q.stateVersion=q.stateVersion+1 where q.activationId=:activation and"
          + " q.state='RUNNING'")
  int cohortChanged(UUID activation);

  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query(
      "update QuizEntity q set"
          + " q.state='CANCELLED',q.completedAt=:now,q.quizDeadline=null,q.endReason=:reason,q.controlVersion=q.controlVersion+1,q.stateVersion=q.stateVersion+1"
          + " where q.activationId=:activation and q.state in ('DRAFT','READY','RUNNING')")
  int cancel(UUID activation, java.time.Instant now, String reason);

  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query("update QuizEntity q set q.currentQuestionId=null where q.activationId=:activation")
  int detachCurrent(UUID activation);
}
