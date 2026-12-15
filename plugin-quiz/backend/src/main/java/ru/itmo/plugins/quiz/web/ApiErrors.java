package ru.itmo.plugins.quiz.web;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

@RestControllerAdvice
public class ApiErrors extends ResponseEntityExceptionHandler {
  @Override
  protected ResponseEntity<Object> handleHttpMessageNotReadable(
      org.springframework.http.converter.HttpMessageNotReadableException exception,
      HttpHeaders headers,
      HttpStatusCode status,
      WebRequest request) {
    Throwable cause = exception;
    while (cause != null) {
      if (cause instanceof RequestBoundaryFilter.BodyLimitExceeded)
        return createResponseEntity(null, headers, HttpStatusCode.valueOf(413), request);
      cause = cause.getCause();
    }
    return createResponseEntity(null, headers, HttpStatusCode.valueOf(400), request);
  }

  @ExceptionHandler(ru.itmo.plugins.quiz.application.QuizFailure.class)
  ResponseEntity<Object> domain(
      ru.itmo.plugins.quiz.application.QuizFailure failure, WebRequest request) {
    var problem =
        ProblemDetail.forStatusAndDetail(
            HttpStatusCode.valueOf(failure.status()), "Request cannot be served");
    problem.setProperty("code", failure.getMessage());
    problem.setProperty(
        "requestId", request.getAttribute("correlationId", WebRequest.SCOPE_REQUEST));
    problem.setProperty("retryable", failure.status() == 503);
    return ResponseEntity.status(failure.status())
        .header("Cache-Control", "no-store")
        .body(problem);
  }

  @ExceptionHandler(ru.itmo.plugins.quiz.domain.DefinitionParser.InvalidDefinition.class)
  ResponseEntity<Object> definition(
      ru.itmo.plugins.quiz.domain.DefinitionParser.InvalidDefinition failure, WebRequest request) {
    var problem =
        ProblemDetail.forStatusAndDetail(HttpStatusCode.valueOf(422), "Request cannot be served");
    problem.setProperty("code", "INVALID_DEFINITION");
    problem.setProperty(
        "requestId", request.getAttribute("correlationId", WebRequest.SCOPE_REQUEST));
    problem.setProperty("retryable", false);
    problem.setProperty(
        "fieldErrors",
        java.util.List.of(
            java.util.Map.of(
                "path",
                failure.field(),
                "code",
                "INVALID_DEFINITION",
                "message",
                "Invalid definition field")));
    return ResponseEntity.status(422).header("Cache-Control", "no-store").body(problem);
  }

  @Override
  protected ResponseEntity<Object> createResponseEntity(
      Object body, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
    var problem = ProblemDetail.forStatusAndDetail(status, "Request cannot be served");
    problem.setProperty("code", "HTTP_" + status.value());
    problem.setProperty(
        "requestId", request.getAttribute("correlationId", WebRequest.SCOPE_REQUEST));
    problem.setProperty("retryable", status.value() == 503);
    var safeHeaders = new HttpHeaders();
    safeHeaders.putAll(headers);
    safeHeaders.setCacheControl("no-store");
    return new ResponseEntity<>(problem, safeHeaders, status);
  }

  @ExceptionHandler(Exception.class)
  ResponseEntity<Object> unexpected(Exception exception, WebRequest request) {
    int status = exception instanceof org.springframework.dao.DataAccessException ? 503 : 500;
    return createResponseEntity(null, new HttpHeaders(), HttpStatusCode.valueOf(status), request);
  }
}
