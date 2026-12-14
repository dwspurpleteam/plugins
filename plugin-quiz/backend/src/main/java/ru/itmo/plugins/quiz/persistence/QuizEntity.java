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
import org.hibernate.annotations.Generated;

@Entity
@Table(name = "quiz")
public class QuizEntity implements org.springframework.data.domain.Persistable<UUID> {
  @Id public UUID id;

  @Column(name = "activation_id", nullable = false)
  public UUID activationId;

  @Column(name = "source_template_id")
  public UUID sourceTemplateId;

  @Column(name = "source_template_version")
  public Long sourceTemplateVersion;

  @Column(length = 200, nullable = false)
  public String title = "";

  @Column(length = 16, nullable = false)
  public String state;

  @Column(name = "current_question_id")
  public UUID currentQuestionId;

  @Column(name = "timer_mode", length = 16)
  public String timerMode = "MANUAL";

  public Integer seconds;

  @Column(name = "allow_change")
  public Boolean allowChange = true;

  @Column(length = 24)
  public String reveal = "AFTER_QUIZ";

  @Column(name = "quiz_deadline")
  public Instant quizDeadline;

  @Column(name = "control_version", nullable = false)
  public long controlVersion;

  @Column(name = "state_version", nullable = false)
  public long stateVersion;

  @Generated
  @Column(name = "created_at", insertable = false, updatable = false)
  public Instant createdAt;

  @Column(name = "started_at")
  public Instant startedAt;

  @Column(name = "completed_at")
  public Instant completedAt;

  @Column(name = "end_reason", length = 64)
  public String endReason;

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

  public QuizSnapshot snapshot() {
    return new QuizSnapshot(
        id,
        activationId,
        title,
        state,
        currentQuestionId,
        timerMode,
        seconds,
        allowChange,
        reveal,
        quizDeadline,
        controlVersion,
        stateVersion,
        endReason);
  }
}
