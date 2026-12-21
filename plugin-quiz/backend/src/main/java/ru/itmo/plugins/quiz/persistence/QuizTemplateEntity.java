package ru.itmo.plugins.quiz.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.Generated;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "quiz_template")
public class QuizTemplateEntity {
  @Id public UUID id;

  @Column(name = "room_id", length = 256, nullable = false)
  public String roomId;

  @Column(length = 16, nullable = false)
  public String state;

  @Column(length = 200, nullable = false)
  public String title;

  @JdbcTypeCode(SqlTypes.JSON)
  @Column(name = "definition_json", nullable = false)
  public String definition;

  @Version public Long version;

  @Generated
  @Column(name = "created_at", insertable = false, updatable = false)
  public Instant createdAt;

  @Column(name = "updated_at", nullable = false)
  public Instant updatedAt;

  @Column(name = "created_by", length = 256, nullable = false)
  public String createdBy;

  @Column(name = "updated_by", length = 256, nullable = false)
  public String updatedBy;
}
