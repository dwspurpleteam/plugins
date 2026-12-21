package ru.itmo.plugins.quiz.persistence;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

public interface DeadlineRepository extends Repository<QuizEntity, UUID> {
  // Two partial indexes, one ordered bounded result, including both deadline kinds.
  @Query(
      value =
          """
          select activation_id,quiz_deadline as due from quiz where state='RUNNING' and quiz_deadline<=:now
          union all select q.activation_id,p.deadline as due from question p join quiz q on q.id=p.quiz_id
          where q.state='RUNNING' and p.state='OPEN' and p.deadline<=:now
          order by due,activation_id
          """,
      nativeQuery = true)
  List<DeadlineCandidate> due(Instant now, Pageable page);
}
