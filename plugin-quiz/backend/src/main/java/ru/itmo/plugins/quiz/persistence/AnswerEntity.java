package ru.itmo.plugins.quiz.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;
import org.springframework.data.domain.Persistable;

@Entity
@Table(name = "answer")
@IdClass(AnswerId.class)
public class AnswerEntity implements Persistable<AnswerId> {
  @Id
  @Column(name = "question_id")
  public UUID questionId;

  @Id
  @Column(name = "subject_id", length = 256)
  public String subjectId;

  @Version
  @Column(name = "revision")
  public long revision;

  @Column(name = "accepted_at")
  public Instant acceptedAt;

  @Transient private boolean newEntity = true;

  @Override
  public AnswerId getId() {
    return new AnswerId(questionId, subjectId);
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
}
