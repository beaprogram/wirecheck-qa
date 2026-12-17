package com.wirecheck;

import java.util.Map;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * An address that matches nothing. A browser gets the error page, and an API client keeps the problem body it had before.
 * Other page errors reach the same template through the Spring Boot error controller.
 */
@ControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
class PageErrors {
    @ExceptionHandler(NoResourceFoundException.class)
    Object missing(NoResourceFoundException exception, HttpServletRequest request) {
        String accept = request.getHeader(HttpHeaders.ACCEPT);
        boolean api = request.getRequestURI().startsWith(request.getContextPath() + "/api/");
        if (!api && accept != null && accept.contains("text/html")) {
            return page(HttpStatus.NOT_FOUND);
        }
        var body = exception.getBody();
        if (body.getInstance() == null) {
            body.setInstance(java.net.URI.create(request.getRequestURI()));
        }
        return ResponseEntity.status(exception.getStatusCode()).body(body);
    }

    static ModelAndView page(HttpStatus status) {
        return new ModelAndView("error", Map.of("status", status.value()), status);
    }
}
