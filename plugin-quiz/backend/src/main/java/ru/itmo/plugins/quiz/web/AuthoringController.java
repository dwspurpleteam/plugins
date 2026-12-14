package ru.itmo.plugins.quiz.web;

import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import ru.itmo.plugins.quiz.application.*;
import ru.itmo.plugins.quiz.platform.LaunchPrincipal;

@RestController
@RequestMapping("/api/v1/activations/{activationId}")
public class AuthoringController {
  private final QuizAuthoringService quizzes;
  private final TemplateService templates;

  public AuthoringController(QuizAuthoringService quizzes, TemplateService templates) {
    this.quizzes = quizzes;
    this.templates = templates;
  }

  @ModelAttribute
  void binding(
      @PathVariable UUID activationId, @AuthenticationPrincipal LaunchPrincipal principal) {
    if (principal == null || !activationId.equals(principal.activationId()))
      throw new QuizFailure(404, "ACTIVATION_BINDING_MISMATCH");
  }

  @PostMapping("/quizzes")
  @ResponseStatus(HttpStatus.CREATED)
  Map<String, Object> create(
      @AuthenticationPrincipal LaunchPrincipal principal, @RequestBody Map<String, Object> body) {
    return quizzes.create(principal, body);
  }

  @GetMapping("/quizzes/{quizId}/definition")
  Map<String, Object> definition(
      @AuthenticationPrincipal LaunchPrincipal principal, @PathVariable UUID quizId) {
    return quizzes.definition(principal, quizId);
  }

  @PutMapping("/quizzes/{quizId}/definition")
  Map<String, Object> update(
      @AuthenticationPrincipal LaunchPrincipal principal,
      @PathVariable UUID quizId,
      @RequestBody Map<String, Object> body) {
    return quizzes.update(principal, quizId, body);
  }

  @PostMapping("/quizzes/{quizId}/ready")
  Map<String, Object> ready(
      @AuthenticationPrincipal LaunchPrincipal principal,
      @PathVariable UUID quizId,
      @RequestBody Map<String, Object> body) {
    return quizzes.ready(principal, quizId, body);
  }

  @GetMapping("/quizzes/{quizId}/export")
  Map<String, Object> export(
      @AuthenticationPrincipal LaunchPrincipal principal,
      @PathVariable UUID quizId,
      jakarta.servlet.http.HttpServletResponse response) {
    response.setHeader(
        "Content-Disposition", "attachment; filename=\"quiz.json\"; filename*=UTF-8''quiz.json");
    return quizzes.export(principal, quizId);
  }

  @PostMapping("/quiz/validate")
  Map<String, Object> validate(
      @AuthenticationPrincipal LaunchPrincipal principal, @RequestBody Map<String, Object> body) {
    return quizzes.validate(principal, body);
  }

  @GetMapping("/library/templates")
  Map<String, Object> list(
      @AuthenticationPrincipal LaunchPrincipal principal,
      @RequestParam(required = false) String cursor,
      @RequestParam(defaultValue = "20") int limit) {
    return templates.list(principal, cursor, limit);
  }

  @PostMapping("/library/templates")
  @ResponseStatus(HttpStatus.CREATED)
  Map<String, Object> createTemplate(
      @AuthenticationPrincipal LaunchPrincipal principal, @RequestBody Map<String, Object> body) {
    return templates.create(principal, body);
  }

  @GetMapping("/library/templates/{templateId}")
  Map<String, Object> template(
      @AuthenticationPrincipal LaunchPrincipal principal, @PathVariable UUID templateId) {
    return templates.get(principal, templateId);
  }

  @PutMapping("/library/templates/{templateId}")
  Map<String, Object> updateTemplate(
      @AuthenticationPrincipal LaunchPrincipal principal,
      @PathVariable UUID templateId,
      @RequestBody Map<String, Object> body) {
    return templates.update(principal, templateId, body);
  }

  @PostMapping("/library/templates/{templateId}/delete")
  Map<String, Object> deleteTemplate(
      @AuthenticationPrincipal LaunchPrincipal principal,
      @PathVariable UUID templateId,
      @RequestBody Map<String, Object> body) {
    return templates.delete(principal, templateId, body);
  }

  @GetMapping("/library/templates/{templateId}/export")
  Map<String, Object> exportTemplate(
      @AuthenticationPrincipal LaunchPrincipal principal,
      @PathVariable UUID templateId,
      jakarta.servlet.http.HttpServletResponse response) {
    response.setHeader(
        "Content-Disposition", "attachment; filename=\"quiz.json\"; filename*=UTF-8''quiz.json");
    return templates.export(principal, templateId);
  }
}
