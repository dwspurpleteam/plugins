package ru.itmo.plugins.quiz.persistence;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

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
}
