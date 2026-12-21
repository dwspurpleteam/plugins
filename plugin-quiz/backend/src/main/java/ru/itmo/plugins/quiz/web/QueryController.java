package ru.itmo.plugins.quiz.web;

import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import ru.itmo.plugins.quiz.application.*;
import ru.itmo.plugins.quiz.platform.LaunchPrincipal;

@RestController
@RequestMapping("/api/v1/activations/{activationId}")
public class QueryController {
  private final QuizQueryService queries;

  public QueryController(QuizQueryService queries) {
    this.queries = queries;
  }

  @ModelAttribute
  void binding(
      @PathVariable UUID activationId, @AuthenticationPrincipal LaunchPrincipal principal) {
    if (principal == null || !activationId.equals(principal.activationId()))
      throw new QuizFailure(404, "ACTIVATION_BINDING_MISMATCH");
  }

  @GetMapping("/state")
  Object state(
      @AuthenticationPrincipal LaunchPrincipal principal,
      @RequestParam(required = false) UUID quizId) {
    return queries.state(principal, quizId);
  }

  @GetMapping("/quizzes/{quizId}/feedback-history")
  QuizViews.HistoryPage history(
      @AuthenticationPrincipal LaunchPrincipal principal,
      @PathVariable UUID quizId,
      @RequestParam(required = false) Integer beforeOrdinal,
      @RequestParam(defaultValue = "20") int limit) {
    return queries.history(principal, quizId, beforeOrdinal, limit);
  }

  @GetMapping("/quizzes/{quizId}/results")
  Object results(
      @AuthenticationPrincipal LaunchPrincipal principal,
      @PathVariable UUID quizId,
      @RequestParam(required = false) UUID questionId) {
    return queries.results(principal, quizId, questionId);
  }
}
