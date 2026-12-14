package ru.itmo.plugins.quiz.persistence;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public record ActivationSnapshot(
    UUID id,
    String callId,
    String roomId,
    String status,
    String sdkStatus,
    long generation,
    byte[] secretFingerprint,
    byte[] immutableControlHash,
    String secretKeyId,
    byte[] secretNonce,
    byte[] activationSecretCiphertext,
    Instant rosterObservedAt,
    long rosterVersion,
    Instant callEndConfirmedAt,
    String recoveryDiagnostic) {
  public Map<String, Object> row() {
    var result = new HashMap<String, Object>();
    result.put("id", id);
    result.put("call_id", callId);
    result.put("room_id", roomId);
    result.put("status", status);
    result.put("sdk_status", sdkStatus);
    result.put("generation", generation);
    result.put("secret_fingerprint", secretFingerprint);
    result.put("immutable_control_hash", immutableControlHash);
    result.put("secret_key_id", secretKeyId);
    result.put("secret_nonce", secretNonce);
    result.put("activation_secret_ciphertext", activationSecretCiphertext);
    result.put("roster_observed_at", rosterObservedAt);
    result.put("roster_version", rosterVersion);
    result.put("call_end_confirmed_at", callEndConfirmedAt);
    result.put("recovery_diagnostic", recoveryDiagnostic);
    return result;
  }
}
