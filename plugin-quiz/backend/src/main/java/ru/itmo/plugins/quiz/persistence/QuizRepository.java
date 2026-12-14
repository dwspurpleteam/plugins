package ru.itmo.plugins.quiz.persistence;

import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface QuizRepository extends JpaRepository<QuizEntity, UUID> {
  long countByActivationIdAndStateIn(UUID activationId, Collection<String> states);

  Optional<QuizEntity> findByIdAndActivationId(UUID id, UUID activationId);

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select q from QuizEntity q where q.id = :id and q.activationId = :activationId")
  Optional<QuizEntity> lock(UUID id, UUID activationId);
}
