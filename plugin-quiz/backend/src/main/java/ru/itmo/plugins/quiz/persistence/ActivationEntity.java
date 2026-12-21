package ru.itmo.plugins.quiz.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "activation")
public class ActivationEntity {
  @Id public UUID id;

  @Column(name = "plugin_id", length = 256)
  public String pluginId;

  @Column(name = "call_id", length = 256)
  public String callId;

  @Column(name = "room_id", length = 256)
  public String roomId;

  @Column(name = "plugin_version", length = 256)
  public String pluginVersion;

  @Column(name = "registry_id", length = 256)
  public String registryId;

  @Column(name = "immutable_control_hash")
  public byte[] immutableControlHash;

  @Column(name = "secret_fingerprint")
  public byte[] secretFingerprint;

  @Column(length = 16)
  public String status;

  @Column(name = "sdk_status", length = 16)
  public String sdkStatus;

  public long generation;

  @Column(name = "activation_secret_ciphertext")
  public byte[] activationSecretCiphertext;

  @Column(name = "secret_nonce")
  public byte[] secretNonce;

  @Column(name = "secret_key_id", length = 64)
  public String secretKeyId;

  @Column(name = "created_at", insertable = false, updatable = false)
  public Instant createdAt;

  @Column(name = "stopped_at")
  public Instant stoppedAt;

  @Column(name = "roster_observed_at")
  public Instant rosterObservedAt;

  @Column(name = "roster_version")
  public long rosterVersion;

  @Column(name = "call_end_confirmed_at")
  public Instant callEndConfirmedAt;

  @Column(name = "lifecycle_checked_at")
  public Instant lifecycleCheckedAt;

  @Column(name = "recovery_diagnostic", length = 64)
  public String recoveryDiagnostic;

  @Column(name = "sdk_retry_count")
  public int sdkRetryCount;

  public ActivationSnapshot snapshot() {
    return new ActivationSnapshot(
        id,
        callId,
        roomId,
        status,
        sdkStatus,
        generation,
        secretFingerprint,
        immutableControlHash,
        secretKeyId,
        secretNonce,
        activationSecretCiphertext,
        rosterObservedAt,
        rosterVersion,
        callEndConfirmedAt,
        recoveryDiagnostic);
  }
}
