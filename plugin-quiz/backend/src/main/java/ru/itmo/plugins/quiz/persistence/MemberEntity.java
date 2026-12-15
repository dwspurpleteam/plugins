package ru.itmo.plugins.quiz.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import java.time.Instant;
import java.util.UUID;
import org.springframework.data.domain.Persistable;

@Entity
@Table(name = "activation_member")
@IdClass(MemberId.class)
public class MemberEntity implements Persistable<MemberId> {
  @Id
  @Column(name = "activation_id")
  public UUID activationId;

  @Id
  @Column(name = "subject_id", length = 256)
  public String subjectId;

  @Column(name = "participant_identity", length = 256)
  public String participantIdentity;

  @Column(name = "member_role", length = 16)
  public String memberRole;

  @Column(name = "present")
  public boolean present;

  @Column(name = "observed_at")
  public Instant observedAt;

  @Transient private boolean newEntity = true;

  @Override
  public MemberId getId() {
    return new MemberId(activationId, subjectId);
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
