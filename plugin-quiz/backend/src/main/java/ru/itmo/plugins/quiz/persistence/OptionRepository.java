package ru.itmo.plugins.quiz.persistence;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface OptionRepository extends JpaRepository<OptionEntity, UUID> {

  @Query(
      """
      select new ru.itmo.plugins.quiz.persistence.OptionDefinitionRow(
          o.id, o.questionId, o.text, o.correct)
      from OptionEntity o, QuestionEntity q
      where q.id = o.questionId and q.quizId = :quiz order by o.ordinal
      """)
  List<OptionDefinitionRow> definition(UUID quiz);
}
