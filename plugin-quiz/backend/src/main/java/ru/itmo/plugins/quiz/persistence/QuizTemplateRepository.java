package ru.itmo.plugins.quiz.persistence;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface QuizTemplateRepository extends JpaRepository<QuizTemplateEntity, UUID> {
  Optional<QuizTemplateEntity> findByIdAndRoomId(UUID id, String roomId);

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select t from QuizTemplateEntity t where t.id = :id and t.roomId = :roomId")
  Optional<QuizTemplateEntity> lock(UUID id, String roomId);

  @Query(
      """
      select new ru.itmo.plugins.quiz.persistence.TemplateSummary(
          t.id, t.title, t.state, t.version, t.updatedAt)
      from QuizTemplateEntity t where t.roomId = :room
      order by t.updatedAt desc, t.id
      """)
  List<TemplateSummary> page(String room, Pageable pageable);

  @Query(
      """
      select new ru.itmo.plugins.quiz.persistence.TemplateSummary(
          t.id, t.title, t.state, t.version, t.updatedAt)
      from QuizTemplateEntity t where t.roomId = :room
          and (t.updatedAt < :after or (t.updatedAt = :after and t.id > :afterId))
      order by t.updatedAt desc, t.id
      """)
  List<TemplateSummary> pageAfter(String room, Instant after, UUID afterId, Pageable pageable);
}
