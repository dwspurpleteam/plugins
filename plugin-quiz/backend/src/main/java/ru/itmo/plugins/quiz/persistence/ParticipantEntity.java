package ru.itmo.plugins.quiz.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "question_participant")
@IdClass(AnswerId.class)
public class ParticipantEntity {
  @Id
  @Column(name = "question_id")
  public UUID questionId;

  @Id
  @Column(name = "subject_id", length = 256)
  public String subjectId;

  @Column(name = "admitted_at", insertable = false, updatable = false)
  public Instant admittedAt;
}
