package ru.itmo.plugins.quiz.web;

import java.util.UUID;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import ru.itmo.plugins.quiz.application.*;
import ru.itmo.plugins.quiz.platform.LaunchPrincipal;
import ru.itmo.plugins.quiz.realtime.NotificationHub;

@RestController
public class EventController {
  private final NotificationHub notifications;

  public EventController(NotificationHub notifications) {
    this.notifications = notifications;
  }

  @GetMapping(value = "/api/v1/activations/{activationId}/events", produces = "text/event-stream")
  SseEmitter events(
      @PathVariable UUID activationId,
      @AuthenticationPrincipal LaunchPrincipal principal,
      HttpServletRequest request) {
    CommandReceiptStore.require(principal, "quiz:read");
    if (!activationId.equals(principal.activationId()))
      throw new QuizFailure(404, "ACTIVATION_BINDING_MISMATCH");
        // Header already strictly validated by LaunchAuthenticationFilter. Never use URL credentials.
        var emitter = notifications.open(principal, request.getHeader("Authorization").substring(7));
    request.setAttribute(
        "quizStreamAuthorized",
        true); // Only this authenticated initial dispatch can mark completion.
        return emitter;
  }
}
