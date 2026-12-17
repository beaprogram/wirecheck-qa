package com.wirecheck;

import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice(assignableTypes = {WireApi.class, TokenApi.class, OperationsApi.class})
class ApiProblems {
    @ExceptionHandler(WireProblem.class)
    ResponseEntity<ProblemDetail> domain(WireProblem problem) {
        var detail = problem(problem.status(), problem.code(), problem.getMessage());
        if (problem.field() != null) {
            detail.setProperty("field", problem.field());
        }
        return ResponseEntity.of(detail).build();
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    ResponseEntity<ProblemDetail> constraint(DataIntegrityViolationException exception) {
        return domain(WireProblem.constraint(exception));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ProblemDetail> unreadable() {
        return ResponseEntity.of(problem(HttpStatus.BAD_REQUEST, "INVALID_BODY", "The JSON body is missing or malformed.")).build();
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ResponseEntity<ProblemDetail> parameter(MethodArgumentTypeMismatchException exception) {
        var detail = problem(HttpStatus.BAD_REQUEST, "INVALID_PARAMETER", "The path or query parameter is invalid.");
        detail.setProperty("field", exception.getName());
        return ResponseEntity.of(detail).build();
    }

    static ProblemDetail problem(HttpStatus status, String code, String detail) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setProperty("code", code);
        return problem;
    }
}
