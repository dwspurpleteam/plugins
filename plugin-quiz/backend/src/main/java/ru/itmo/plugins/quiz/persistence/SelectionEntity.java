package ru.itmo.plugins.quiz.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import java.util.UUID;
import org.springframework.data.domain.Persistable;

@Entity
@Table(name = "answer_selection")
@IdClass(SelectionId.class)
public class SelectionEntity implements Persistable<SelectionId> {
  @Id
  @Column(name = "question_id")
  public UUID questionId;

  @Id
  @Column(name = "subject_id", length = 256)
  public String subjectId;

  @Id
  @Column(name = "option_id")
  public UUID optionId;

  @Transient private boolean newEntity = true;

  @Override
  public SelectionId getId() {
    return new SelectionId(questionId, subjectId, optionId);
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
