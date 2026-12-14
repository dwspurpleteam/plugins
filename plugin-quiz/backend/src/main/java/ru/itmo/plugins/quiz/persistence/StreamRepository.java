package ru.itmo.plugins.quiz.persistence;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

public interface StreamRepository extends Repository<QuizEntity, UUID> {
  // LATERAL retains a single consistent snapshot and an indexed LIMIT 1 per activation.
  @Query(
      value =
          """
          select a.status,q.id,q.control_version,q.state_version,coalesce(ans.revision,0) as revision
          from activation a left join lateral (
            select id,current_question_id,control_version,state_version from quiz
            where activation_id=a.id order by created_at desc,id desc limit 1) q on true
          left join answer ans on ans.question_id=q.current_question_id and ans.subject_id=:subject
          where a.id=:activation and a.call_id=:call and a.room_id=:room
          """,
      nativeQuery = true)
  Optional<StreamVersion> version(UUID activation, String call, String room, String subject);
}
