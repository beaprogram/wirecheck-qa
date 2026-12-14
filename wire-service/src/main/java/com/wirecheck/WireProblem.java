package com.wirecheck;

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

    static WireProblem missing(String code, String detail) {
        return new WireProblem(HttpStatus.NOT_FOUND, code, detail, null);
    }
}
