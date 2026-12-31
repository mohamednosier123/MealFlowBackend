package com.app.shared.web;

import com.app.shared.ConflictException;
import com.app.shared.DomainException;
import com.app.shared.NotFoundException;
import com.app.shared.UnauthorizedException;
import jakarta.validation.ConstraintViolationException;
import java.util.List;
import java.util.Map;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
class ApiExceptionHandler {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler(NotFoundException.class)
    ProblemDetail notFound(NotFoundException e) { return problem(HttpStatus.NOT_FOUND, e); }

    @ExceptionHandler(ConflictException.class)
    ProblemDetail conflict(ConflictException e) { return problem(HttpStatus.CONFLICT, e); }

    @ExceptionHandler(UnauthorizedException.class)
    ProblemDetail unauthorized(UnauthorizedException e) { return problem(HttpStatus.UNAUTHORIZED, e); }

    /**
     * The status the code chose, with the reason it wrote. Without this the framework answered a rate-limited login
     * with a bare 401 and no body, so the app told the person their password was wrong when it was only too many tries.
     */
    @ExceptionHandler(org.springframework.web.server.ResponseStatusException.class)
    org.springframework.http.ResponseEntity<ProblemDetail> status(org.springframework.web.server.ResponseStatusException e) {
        String reason = e.getReason() == null || e.getReason().isBlank() ? "Request refused" : e.getReason();
        var body = ProblemDetail.forStatusAndDetail(e.getStatusCode(), reason);
        var response = org.springframework.http.ResponseEntity.status(e.getStatusCode()).body(body);
        if (e.getStatusCode().value() == 429) response.getHeaders().add("Retry-After", "900");
        return response;
    }

    /** Typically a concurrent request that used the same idempotency key; the client should retry and will get the original result. */
    @ExceptionHandler(DataIntegrityViolationException.class)
    ProblemDetail integrity(DataIntegrityViolationException e) {
        // A conflict with no reason in the log is a conflict nobody can fix: name the constraint that refused the write.
        log.warn("Data integrity violation: {}", mostSpecific(e).getMessage());
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, "Conflicting concurrent update, retry the request");
    }

    private static Throwable mostSpecific(Throwable e) {
        Throwable cause = e;
        while (cause.getCause() != null && cause.getCause() != cause) cause = cause.getCause();
        return cause;
    }

    @ExceptionHandler(OptimisticLockingFailureException.class)
    ProblemDetail stale(OptimisticLockingFailureException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, "Someone else changed this at the same time, reload and try again");
    }

    @ExceptionHandler(DomainException.class)
    ProblemDetail domain(DomainException e) { return problem(HttpStatus.BAD_REQUEST, e); }

    /** A rejected body used to answer with a bare 400 and no clue which field was wrong. Every field error is now named. */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    ProblemDetail invalidBody(MethodArgumentNotValidException e) {
        var pd = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "One or more fields are invalid");
        List<Map<String, String>> errors = e.getBindingResult().getFieldErrors().stream()
                .map(f -> Map.of("field", f.getField(), "message", String.valueOf(f.getDefaultMessage())))
                .toList();
        pd.setProperty("errors", errors);
        return pd;
    }

    /** Validation on query parameters and path variables, where there is no body to bind. */
    @ExceptionHandler(ConstraintViolationException.class)
    ProblemDetail invalidParameter(ConstraintViolationException e) {
        var pd = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "One or more parameters are invalid");
        List<Map<String, String>> errors = e.getConstraintViolations().stream()
                .map(v -> Map.of("field", v.getPropertyPath().toString(), "message", String.valueOf(v.getMessage())))
                .toList();
        pd.setProperty("errors", errors);
        return pd;
    }

    /** Domain guards that throw a plain IllegalArgumentException were surfacing as 500; they are client errors. */
    @ExceptionHandler(IllegalArgumentException.class)
    ProblemDetail illegalArgument(IllegalArgumentException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, String.valueOf(e.getMessage()));
    }

    private static ProblemDetail problem(HttpStatus status, Exception e) {
        return ProblemDetail.forStatusAndDetail(status, e.getMessage());
    }
}
