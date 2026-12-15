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
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.springframework.data.domain.Persistable;

@Entity
@Table(name = "command_receipt")
@IdClass(ReceiptId.class)
public class ReceiptEntity implements Persistable<ReceiptId> {
  @Id
  @Column(name = "activation_id")
  public UUID activationId;

  @Id
  @Column(name = "subject_id", length = 256)
  public String subjectId;

  @Id
  @Column(name = "request_id")
  public UUID requestId;

  @Column(name = "quiz_id")
  public UUID quizId;

  @Column(name = "kind", length = 64)
  public String kind;

  @Column(name = "payload_hash")
  public byte[] payloadHash;

  @Column(name = "outcome_code", length = 64)
  public String outcomeCode;

  @Column(name = "http_status")
  public int httpStatus;

  @JdbcTypeCode(SqlTypes.JSON)
  @Column(name = "result_json")
  public String resultJson;

  @Transient private boolean newEntity = true;

  @Override
  public ReceiptId getId() {
    return new ReceiptId(activationId, subjectId, requestId);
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
