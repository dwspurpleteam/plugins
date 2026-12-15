package ru.itmo.plugins.quiz.persistence;

import java.time.Instant;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

@Transactional
public interface CohortRepository extends JpaRepository<ParticipantEntity, AnswerId> {
  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query(
      value =
          "insert into question_participant(question_id,subject_id,admitted_at) values"
              + " (:question,:subject,:now) on conflict do nothing",
      nativeQuery = true)
  int admit(UUID question, String subject, Instant now);

  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query(
      value =
          """
          insert into question_participant(question_id,subject_id,admitted_at)
          select :question,subject_id,:opened from activation_member where activation_id=:activation and present=true
          on conflict do nothing
          """,
      nativeQuery = true)
  int open(UUID question, UUID activation, Instant opened);

  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query(
      value =
          """
          insert into question_participant(question_id,subject_id)
          select p.id,m.subject_id from question p join quiz q on q.id=p.quiz_id
            join activation_member m on m.activation_id=q.activation_id
          where q.activation_id=:activation and q.state='RUNNING' and p.state='OPEN' and m.present=true
          on conflict do nothing
          """,
      nativeQuery = true)
  int reconcile(UUID activation);
}
