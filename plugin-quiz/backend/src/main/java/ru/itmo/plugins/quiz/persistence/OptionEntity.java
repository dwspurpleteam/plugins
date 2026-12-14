package ru.itmo.plugins.quiz.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import java.util.UUID;

@Entity
@Table(name = "question_option")
public class OptionEntity implements org.springframework.data.domain.Persistable<UUID> {
  @Id public UUID id;

  @Column(name = "question_id", nullable = false)
  public UUID questionId;

  public int ordinal;

  @Column(length = 1000, nullable = false)
  public String text;

  @Column(name = "is_correct", nullable = false)
  public boolean correct;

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
}
