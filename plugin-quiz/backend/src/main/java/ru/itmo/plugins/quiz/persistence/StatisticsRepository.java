package ru.itmo.plugins.quiz.persistence;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

public interface StatisticsRepository extends Repository<QuestionEntity, UUID> {
  @Query(
      value =
          """
          WITH keys AS (SELECT q.id,coalesce(array_agg(o.id ORDER BY o.id) FILTER(WHERE o.is_correct),ARRAY[]::uuid[]) AS key
                             FROM question q LEFT JOIN question_option o ON o.question_id=q.id WHERE q.quiz_id=:quiz GROUP BY q.id),
                         selections AS (SELECT s.question_id,s.subject_id,array_agg(s.option_id ORDER BY s.option_id) AS selected
                             FROM answer_selection s JOIN question q ON q.id=s.question_id WHERE q.quiz_id=:quiz GROUP BY s.question_id,s.subject_id)
                         SELECT k.id,count(p.subject_id) AS expected_count,count(s.subject_id) AS answered_count,
                             count(p.subject_id) FILTER(WHERE cardinality(k.key)>0) AS graded_count,
                             count(s.subject_id) FILTER(WHERE cardinality(k.key)>0 AND s.selected=k.key) AS correct_count,
                             count(s.subject_id) FILTER(WHERE cardinality(k.key)>0 AND s.selected<>k.key AND s.selected && k.key) AS partial_count,
                             count(s.subject_id) FILTER(WHERE cardinality(k.key)>0 AND NOT(s.selected && k.key)) AS incorrect_count,
                             count(s.subject_id) FILTER(WHERE cardinality(k.key)=0) AS ungraded_count
                         FROM keys k LEFT JOIN question_participant p ON p.question_id=k.id
                             LEFT JOIN selections s ON s.question_id=p.question_id AND s.subject_id=p.subject_id GROUP BY k.id
          """,
      nativeQuery = true)
  List<QuestionCounts> counts(UUID quiz);
}
