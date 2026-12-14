package ru.itmo.plugins.quiz.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "question")
public class QuestionEntity implements org.springframework.data.domain.Persistable<UUID> {
  @Id public UUID id;

  @Column(name = "quiz_id", nullable = false)
  public UUID quizId;

  public int ordinal;

  @Column(length = 4000, nullable = false)
  public String text;

  @Column(name = "choice_type", length = 16)
  public String choiceType;

  @Column(length = 16, nullable = false)
  public String state = "NOT_OPENED";

  @Column(name = "opened_at")
  public Instant openedAt;

  @Column(name = "closed_at")
  public Instant closedAt;

  public Instant deadline;

  @Column(name = "close_reason", length = 64)
  public String closeReason;

  @Column(name = "cohort_basis", length = 24, nullable = false)
  public String cohortBasis = "RECOVERY_LAST_KNOWN";

  @Column(name = "cohort_observed_at")
  public Instant cohortObservedAt;

  @Transient private boolean newEntity = true;

  @Override
  public UUID getId() {
    return id;
  }

  @Override
  public boolean isNew() {
    return newEntity;
  }

  @PostLoad
  @PostPersist
  private void persisted() {
    newEntity = false;
  }

  public QuestionSnapshot snapshot() {
    return new QuestionSnapshot(
        id,
        quizId,
        ordinal,
        text,
        choiceType,
        state,
        openedAt,
        closedAt,
        deadline,
        closeReason,
        cohortBasis,
        cohortObservedAt);
  }
}
