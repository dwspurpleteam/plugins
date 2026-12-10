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
    @Override protected ResponseEntity<Object> createResponseEntity(Object body, HttpHeaders headers,
            HttpStatusCode status, WebRequest request) {
        var problem = ProblemDetail.forStatusAndDetail(status, "Request cannot be served");
        problem.setProperty("code", "HTTP_" + status.value());
        problem.setProperty("requestId", request.getAttribute("correlationId", WebRequest.SCOPE_REQUEST));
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
