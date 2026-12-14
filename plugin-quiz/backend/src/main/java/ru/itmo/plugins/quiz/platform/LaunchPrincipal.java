package ru.itmo.plugins.quiz.platform;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Current authority response, never constructed from browser identity/role claims. */
public record LaunchPrincipal(
    UUID activationId,
    String callId,
    String roomId,
    String subjectId,
    String pluginId,
    String participantIdentity,
    String role,
    List<String> permissions,
    Instant expiresAt,
    boolean identified) {
  public LaunchPrincipal {
    if (activationId == null
        || expiresAt == null
        || !identified
        || !"quiz".equals(pluginId)
        || !Set.of("speaker", "moderator").contains(role == null ? "" : role)
        || permissions == null
        || permissions.size() > 3
        || permissions.stream()
            .anyMatch(
                p -> p == null || !Set.of("quiz:read", "quiz:answer", "quiz:manage").contains(p))
        || (!"moderator".equals(role) && permissions.contains("quiz:manage"))) {
      throw new IllegalArgumentException("Invalid Meet principal");
    }
    for (String value : new String[] {callId, roomId, subjectId, participantIdentity}) {
      if (value == null || value.isEmpty() || value.codePointCount(0, value.length()) > 256) {
        throw new IllegalArgumentException("Invalid Meet principal");
      }
    }
    permissions = List.copyOf(permissions);
  }
}
