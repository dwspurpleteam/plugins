package ru.itmo.plugins.quiz.web;

import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import tools.jackson.databind.json.JsonMapper;

public final class Problems {
  private static final JsonMapper JSON = JsonMapper.builder().build();

  private Problems() {}

  public static void write(HttpServletResponse response, int status, String code, String requestId)
      throws IOException {
    var problem =
        ProblemDetail.forStatusAndDetail(HttpStatus.valueOf(status), "Request cannot be served");
    problem.setProperty("code", code);
    problem.setProperty("requestId", requestId);
    problem.setProperty("retryable", status == 503);
        // Explicit wire fields also work outside MVC's ProblemDetail mixin registration.
        response.setStatus(status);
    response.setContentType("application/problem+json");
    JSON.writeValue(
        response.getOutputStream(),
        java.util.Map.of(
            "type",
            "about:blank",
            "title",
            problem.getTitle(),
            "status",
            status,
            "detail",
            problem.getDetail(),
            "code",
            code,
            "requestId",
            requestId,
            "retryable",
            status == 503));
  }
}
