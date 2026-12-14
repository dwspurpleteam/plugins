package ru.itmo.plugins.quiz.web;

import java.util.Map;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import ru.itmo.plugins.quiz.application.*;
import ru.itmo.plugins.quiz.platform.LaunchPrincipal;

@RestController
@RequestMapping("/api/v1/activations/{activationId}")
public class RuntimeController {
  private final QuizCommandService commands;
  private final AnswerService answers;

  public RuntimeController(QuizCommandService commands, AnswerService answers) {
    this.commands = commands;
    this.answers = answers;
  }

  @ModelAttribute
  void binding(
      @PathVariable UUID activationId, @AuthenticationPrincipal LaunchPrincipal principal) {
    if (principal == null || !activationId.equals(principal.activationId()))
      throw new QuizFailure(404, "ACTIVATION_BINDING_MISMATCH");
  }

  @PostMapping("/commands")
  Map<String, Object> command(
      @AuthenticationPrincipal LaunchPrincipal principal, @RequestBody Map<String, Object> body) {
    return commands.command(principal, body);
  }

  @PostMapping("/answers")
  Map<String, Object> answer(
      @AuthenticationPrincipal LaunchPrincipal principal, @RequestBody Map<String, Object> body) {
    return answers.answer(principal, body);
  }
}
