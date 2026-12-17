package com.wirecheck;

import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;

final class WireProblem extends RuntimeException {
    private final HttpStatus status;
    private final String code;
    private final String field;

    WireProblem(HttpStatus status, String code, String detail, String field) {
        super(detail);
        this.status = status;
        this.code = code;
        this.field = field;
    }

    HttpStatus status() { return status; }
    String code() { return code; }
    String field() { return field; }

    static WireProblem invalid(String code, String field, String detail) {
        return new WireProblem(HttpStatus.BAD_REQUEST, code, detail, field);
    }

    static WireProblem conflict(String code, String detail) {
        return new WireProblem(HttpStatus.CONFLICT, code, detail, null);
    }

    static WireProblem forbidden(String code, String detail) {
        return new WireProblem(HttpStatus.FORBIDDEN, code, detail, null);
    }

    /**
     * A constraint violation means an application check is missing or wrong. The caller gets a
     * business error without database details, and the error log keeps the cause.
     */
    static WireProblem constraint(DataIntegrityViolationException cause) {
        LoggerFactory.getLogger(WireProblem.class).error("A database constraint stopped a change that the application allowed.", cause);
        return cause instanceof DuplicateKeyException
                ? conflict("DATA_CONFLICT", "The change conflicts with an existing record.")
                : new WireProblem(HttpStatus.UNPROCESSABLE_ENTITY, "DATA_RULE_VIOLATION",
                        "The change breaks a data rule and was not saved.", null);
    }

    static WireProblem missing(String code, String detail) {
        return new WireProblem(HttpStatus.NOT_FOUND, code, detail, null);
    }
}
