package ru.itmo.plugins.quiz.platform;

import java.time.Instant;
import java.util.List;
import java.util.Set;

/** Quiz admission and business permissions are local product policy. */
public final class QuizAccessPolicy {
  private QuizAccessPolicy() {}

  public static boolean eligible(
      MeetContextClient.Identity identity,
      String role,
      java.util.Map<String, Boolean> permissions) {
    return identity != null
        && identity.identified()
        && Set.of("account", "personal-member").contains(identity.kind())
        && permissions != null
        && Boolean.TRUE.equals(permissions.get("meetingJoin"))
        && Set.of("speaker", "moderator").contains(role == null ? "" : role);
  }

  public static LaunchPrincipal principal(MeetContextClient.PlatformPrincipal p) {
    if (p.identity() == null || !p.identity().identified())
      throw new MeetContextClient.VerificationFailure(403, "QUIZ_IDENTIFICATION_REQUIRED");
    if (!eligible(p.identity(), p.platformRole(), p.platformPermissions()))
      throw new MeetContextClient.VerificationFailure(403);
    return new LaunchPrincipal(
        p.activationId(),
        p.runtimeCallId(),
        p.roomId(),
        p.subjectId(),
        p.pluginId(),
        p.session().id(),
        p.platformRole(),
        "moderator".equals(p.platformRole())
            ? List.of("quiz:read", "quiz:answer", "quiz:manage")
            : List.of("quiz:read", "quiz:answer"),
        p.expiresAt(),
        true);
  }
}
