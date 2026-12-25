package ru.adops.app;

import org.springframework.http.HttpStatus;

final class PlanOnlyProblem extends RuntimeException {
    final HttpStatus status;
    final String code;
    PlanOnlyProblem(HttpStatus status,String code,String message) { super(message); this.status=status; this.code=code; }
    static PlanOnlyProblem bad(String code,String msg) { return new PlanOnlyProblem(HttpStatus.BAD_REQUEST,code,msg); }
    static PlanOnlyProblem missing() { return new PlanOnlyProblem(HttpStatus.NOT_FOUND,"NOT_FOUND","Resource not found"); }
    static PlanOnlyProblem conflict(String code,String msg) { return new PlanOnlyProblem(HttpStatus.CONFLICT,code,msg); }
    static PlanOnlyProblem denied() { return new PlanOnlyProblem(HttpStatus.FORBIDDEN,"FORBIDDEN","Owner role required"); }
}
