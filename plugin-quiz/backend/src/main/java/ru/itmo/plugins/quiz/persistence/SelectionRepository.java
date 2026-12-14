package ru.itmo.plugins.quiz.persistence;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

@Transactional
public interface SelectionRepository extends JpaRepository<SelectionEntity, SelectionId> {
  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query("delete from SelectionEntity s where s.questionId=:question and s.subjectId=:subject")
  int remove(UUID question, String subject);

  @Query(
      "select new ru.itmo.plugins.quiz.persistence.SelectionView(s.questionId,s.optionId) from"
          + " SelectionEntity s,QuestionEntity q where s.questionId=q.id and q.quizId=:quiz and"
          + " s.subjectId=:subject order by s.optionId")
  List<SelectionView> own(UUID quiz, String subject);

  @Query(
      "select new ru.itmo.plugins.quiz.persistence.OptionVotes(s.optionId,count(s)) from"
          + " SelectionEntity s,QuestionEntity q where s.questionId=q.id and q.quizId=:quiz group"
          + " by s.optionId")
  List<OptionVotes> votes(UUID quiz);
}
