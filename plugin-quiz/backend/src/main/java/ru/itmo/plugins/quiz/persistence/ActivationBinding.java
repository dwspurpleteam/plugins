package ru.itmo.plugins.quiz.persistence;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Request checks and views do not need credential ciphertext or a managed activation entity. */
public record ActivationBinding(
    UUID id,
    String callId,
    String roomId,
    String status,
    String sdkStatus,
    Instant rosterObservedAt,
    String recoveryDiagnostic) {
  public Map<String, Object> row() {
    var row = new HashMap<String, Object>();
    row.put("id", id);
    row.put("call_id", callId);
    row.put("room_id", roomId);
    row.put("status", status);
    row.put("sdk_status", sdkStatus);
    row.put("roster_observed_at", rosterObservedAt);
    row.put("recovery_diagnostic", recoveryDiagnostic);
    return row;
  }
}
