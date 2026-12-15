package ru.itmo.plugins.quiz.persistence;

import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.transaction.annotation.Transactional;

@Transactional
public interface ActivationRepository extends JpaRepository<ActivationEntity, UUID> {
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query(
      "select new"
          + " ru.itmo.plugins.quiz.persistence.ActivationBinding(a.id,a.callId,a.roomId,a.status,a.sdkStatus,a.rosterObservedAt,a.recoveryDiagnostic)"
          + " from ActivationEntity a where a.id=:id")
  Optional<ActivationBinding> lockBinding(UUID id);

  @Query(
      "select new"
          + " ru.itmo.plugins.quiz.persistence.ActivationBinding(a.id,a.callId,a.roomId,a.status,a.sdkStatus,a.rosterObservedAt,a.recoveryDiagnostic)"
          + " from ActivationEntity a where a.id=:id")
  Optional<ActivationBinding> binding(UUID id);

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select a from ActivationEntity a where a.id=:id")
  Optional<ActivationEntity> lock(UUID id);

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = "-2"))
  @Query(
      "select a from ActivationEntity a where a.id=:id and a.status='STOPPED' and"
          + " a.callEndConfirmedAt<=:threshold")
  Optional<ActivationEntity> lockRetained(UUID id, Instant threshold);

  @Query(
      "select new ru.itmo.plugins.quiz.persistence.ActivationSnapshot(a.id, a.callId, a.roomId,"
          + " a.status, a.sdkStatus, a.generation, a.secretFingerprint, a.immutableControlHash,"
          + " a.secretKeyId, a.secretNonce, a.activationSecretCiphertext, a.rosterObservedAt,"
          + " a.rosterVersion, a.callEndConfirmedAt, a.recoveryDiagnostic) from ActivationEntity a"
          + " where a.id=:id")
  Optional<ActivationSnapshot> snapshot(UUID id);

  @Query(
      "select new ru.itmo.plugins.quiz.persistence.ActivationSnapshot(a.id, a.callId, a.roomId,"
          + " a.status, a.sdkStatus, a.generation, a.secretFingerprint, a.immutableControlHash,"
          + " a.secretKeyId, a.secretNonce, a.activationSecretCiphertext, a.rosterObservedAt,"
          + " a.rosterVersion, a.callEndConfirmedAt, a.recoveryDiagnostic) from ActivationEntity a"
          + " where a.id=:id and a.generation=:generation and a.status<>'STOPPED'")
  Optional<ActivationSnapshot> credential(UUID id, long generation);

  @Query(
      "select new ru.itmo.plugins.quiz.persistence.ActivationSnapshot(a.id, a.callId, a.roomId,"
          + " a.status, a.sdkStatus, a.generation, a.secretFingerprint, a.immutableControlHash,"
          + " a.secretKeyId, a.secretNonce, a.activationSecretCiphertext, a.rosterObservedAt,"
          + " a.rosterVersion, a.callEndConfirmedAt, a.recoveryDiagnostic) from ActivationEntity a"
          + " where a.status<>'STOPPED' order by a.createdAt")
  List<ActivationSnapshot> recoverable();

  long countByStatusNot(String status);

  @Query(value = "select cast(pg_advisory_xact_lock(:key) as text)", nativeQuery = true)
  String capacityLock(long key);

  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query(
      value =
          """
          insert into activation(id,plugin_id,call_id,plugin_version,registry_id,immutable_control_hash,
            secret_fingerprint,status,sdk_status,generation,activation_secret_ciphertext,secret_nonce,secret_key_id)
          values (:id,'quiz',:call,:version,:registry,:binding,:fingerprint,'STARTING','CONNECTING',1,:ciphertext,:nonce,:keyId)
          on conflict do nothing
          """,
      nativeQuery = true)
  int prepare(
      UUID id,
      String call,
      String version,
      String registry,
      byte[] binding,
      byte[] fingerprint,
      byte[] ciphertext,
      byte[] nonce,
      String keyId);

  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query(
      value =
          """
          insert into activation(id,plugin_id,call_id,secret_fingerprint,status,sdk_status,stopped_at)
          values (:id,'quiz',:call,:fingerprint,'STOPPED','STOPPED',clock_timestamp()) on conflict do nothing
          """,
      nativeQuery = true)
  int tombstone(UUID id, String call, byte[] fingerprint);

  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query(
      "update ActivationEntity a set"
          + " a.status='STOPPED',a.sdkStatus='STOPPED',a.generation=a.generation+1,a.stoppedAt=:now"
          + " where a.id=:id")
  int stop(UUID id, Instant now);

  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query(
      "update ActivationEntity a set"
          + " a.status='ACTIVE',a.sdkStatus='CONNECTED',a.recoveryDiagnostic=null where a.id=:id"
          + " and a.generation=:generation and a.status<>'STOPPED'")
  int connected(UUID id, long generation);

  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query(
      "update ActivationEntity a set"
          + " a.sdkStatus='CONNECTING',a.recoveryDiagnostic='RECOVERING',a.sdkRetryCount=0 where"
          + " a.status<>'STOPPED'")
  int recovering();

  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query(
      "update ActivationEntity a set"
          + " a.sdkStatus='DEGRADED',a.recoveryDiagnostic=:code,a.sdkRetryCount=a.sdkRetryCount+1"
          + " where a.id=:id and a.generation=:generation and a.status<>'STOPPED'")
  int failed(UUID id, long generation, String code);

  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query(
      "update ActivationEntity a set a.sdkStatus='DEGRADED' where a.id=:id and"
          + " a.generation=:generation and a.status<>'STOPPED'")
  int disconnected(UUID id, long generation);

  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query(
      "update ActivationEntity a set"
          + " a.secretKeyId=:keyId,a.secretNonce=:nonce,a.activationSecretCiphertext=:ciphertext"
          + " where a.id=:id")
  int rotate(UUID id, String keyId, byte[] nonce, byte[] ciphertext);

  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query("update ActivationEntity a set a.roomId=:room where a.id=:id")
  int bindRoom(UUID id, String room);

  @Query("select a.sdkStatus from ActivationEntity a where a.id=:id")
  String sdkStatus(UUID id);

  @Query(
      "select a.id from ActivationEntity a where a.callEndConfirmedAt is null and"
          + " (a.lifecycleCheckedAt is null or a.lifecycleCheckedAt<=:threshold) order by"
          + " a.lifecycleCheckedAt nulls first,a.createdAt,a.id")
  List<UUID> due(Instant threshold, Pageable page);

  @Query(
      "select a.id from ActivationEntity a where a.status='STOPPED' and"
          + " a.callEndConfirmedAt<=:threshold order by a.callEndConfirmedAt,a.id")
  List<UUID> retained(Instant threshold, Pageable page);

  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query(
      "update ActivationEntity a set a.lifecycleCheckedAt=:now where a.id=:id and"
          + " a.callEndConfirmedAt is null")
  int checked(UUID id, Instant now);

  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query(
      """
      update ActivationEntity a set a.status='STOPPED',a.sdkStatus='STOPPED',
        a.stoppedAt=coalesce(a.stoppedAt,:now),
        a.generation=a.generation+case when a.status='STOPPED' then 0 else 1 end,
        a.callEndConfirmedAt=:ended,a.lifecycleCheckedAt=:now,a.roomId=coalesce(a.roomId,:room)
      where a.id=:id
      """)
  int confirmEnd(UUID id, Instant now, Instant ended, String room);

  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query(
      "update ActivationEntity a set a.lifecycleCheckedAt=:now,a.roomId=coalesce(a.roomId,:room)"
          + " where a.id=:id")
  int observed(UUID id, Instant now, String room);

  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query(
      """
      update ActivationEntity a set a.status='STOPPED',a.sdkStatus='STOPPED',a.stoppedAt=:now,
        a.callEndConfirmedAt=coalesce(a.callEndConfirmedAt,:ended),a.generation=a.generation+1
      where a.id=:id and a.generation=:generation and a.status<>'STOPPED'
      """)
  int endFromRoster(UUID id, long generation, Instant now, Instant ended);

  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query(
      "update ActivationEntity a set"
          + " a.roomId=:room,a.rosterVersion=:version,a.rosterObservedAt=:observed where a.id=:id")
  int roster(UUID id, String room, long version, Instant observed);

  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query("delete from ActivationEntity a where a.id=:id")
  int purge(UUID id);
}
