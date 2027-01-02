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

    /**
     * Every refusal carries a machine code apart from its text. The app translates the code into the reader's own
     * sentence; the text stays for whoever reads the logs, so an English sentence never has to reach a screen.
     * A message written as {@code CODE: what happened} gives the code itself; anything else is named by its status.
     */
    private static final java.util.regex.Pattern CODE =
            java.util.regex.Pattern.compile("^([A-Z][A-Z0-9_]{2,})(?::\\s*(.*))?$", java.util.regex.Pattern.DOTALL);

    static org.springframework.http.ProblemDetail withCode(org.springframework.http.ProblemDetail pd, String message, String fallback) {
        String text = message == null ? "" : message.trim();
        var m = CODE.matcher(text);
        if (m.matches()) {
            pd.setProperty("code", m.group(1));
            String rest = m.group(2) == null ? "" : m.group(2).trim();
            pd.setDetail(rest.isEmpty() ? m.group(1) : rest);
        } else {
            pd.setProperty("code", fallback);
            if (!text.isEmpty()) pd.setDetail(text);
        }
        return pd;
    }

    private static String codeFor(org.springframework.http.HttpStatusCode status) {
        return switch (status.value()) {
            case 400 -> "BAD_REQUEST";
            case 401 -> "AUTHENTICATION_REQUIRED";
            case 403 -> "FORBIDDEN";
            case 404 -> "NOT_FOUND";
            case 409 -> "CONFLICT";
            case 429 -> "TOO_MANY_REQUESTS";
            default -> "REFUSED";
        };
    }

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
        var body = withCode(ProblemDetail.forStatusAndDetail(e.getStatusCode(), reason), reason, codeFor(e.getStatusCode()));
        var response = org.springframework.http.ResponseEntity.status(e.getStatusCode()).body(body);
        if (e.getStatusCode().value() == 429) response.getHeaders().add("Retry-After", "900");
        return response;
    }

    /** Typically a concurrent request that used the same idempotency key; the client should retry and will get the original result. */
    @ExceptionHandler(DataIntegrityViolationException.class)
    ProblemDetail integrity(DataIntegrityViolationException e) {
        // A conflict with no reason in the log is a conflict nobody can fix: name the constraint that refused the write.
        log.warn("Data integrity violation: {}", mostSpecific(e).getMessage());
        // One order is settled once. When that is what refused the write, "conflicting concurrent update, retry" is a lie
        // that sends finance round the same loop for ever: the answer is the settlement it is already inside.
        String detail = mostSpecific(e).getMessage() == null ? "" : mostSpecific(e).getMessage();
        if (detail.contains("uq_settled_source"))
            return withCode(ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
                            "an order in this period is already in another settlement; void that one first"),
                    "SETTLEMENT_ORDER_ALREADY_SETTLED", "SETTLEMENT_ORDER_ALREADY_SETTLED");
        return withCode(ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, "Conflicting concurrent update, retry the request"),
                null, "CONFLICT");
    }

    private static Throwable mostSpecific(Throwable e) {
        Throwable cause = e;
        while (cause.getCause() != null && cause.getCause() != cause) cause = cause.getCause();
        return cause;
    }

    @ExceptionHandler(OptimisticLockingFailureException.class)
    ProblemDetail stale(OptimisticLockingFailureException e) {
        return withCode(ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, "Someone else changed this at the same time, reload and try again"),
                null, "CONFLICT");
    }

    /**
     * A method-level role rule refuses with its own exception. It has to look like every other refusal: the same body,
     * and a code the app can read, so a refused screen never shows the framework's sentence.
     */
    @ExceptionHandler(org.springframework.security.access.AccessDeniedException.class)
    ProblemDetail denied(org.springframework.security.access.AccessDeniedException e) {
        var pd = ProblemDetail.forStatusAndDetail(HttpStatus.FORBIDDEN, "Your role is not allowed to do this");
        pd.setProperty("code", "FORBIDDEN");
        return pd;
    }

    @ExceptionHandler(DomainException.class)
    ProblemDetail domain(DomainException e) { return problem(HttpStatus.BAD_REQUEST, e); }

    /**
     * A body the reader could not read - a date with no time zone, a number where a word was expected - used to answer a
     * bare 400 with nothing in it. The field and the shape it wanted are named instead.
     */
    @ExceptionHandler(org.springframework.http.converter.HttpMessageNotReadableException.class)
    ProblemDetail unreadableBody(org.springframework.http.converter.HttpMessageNotReadableException e) {
        String detail = "the request body could not be read";
        // Every cause in the chain, not only the deepest: Jackson puts the wanted type in the outer message and the
        // parser's complaint in the innermost one, and the field is only in the reference chain.
        StringBuilder all = new StringBuilder();
        for (Throwable t = e; t != null; t = t.getCause()) {
            all.append(t.getMessage()).append(" | ");
            if (t.getCause() == t) break;
        }
        String message = all.toString();
        // The field is named in the reference chain, as ["visitAt"]; the bare quoted strings in the message are values.
        java.util.regex.Matcher field = java.util.regex.Pattern.compile("\\[\"([A-Za-z0-9_]+)\"\\]").matcher(message);
        if (message.contains("OffsetDateTime") || message.contains("LocalDate") || message.contains("Instant")) {
            detail = "a date and time needs the time zone as well: send 2027-01-05T09:00:00Z or 2027-01-05T09:00:00+02:00, "
                    + "not a date on its own";
        } else if (message.contains("java.lang.Integer") || message.contains("java.math.BigDecimal") || message.contains("java.lang.Long")) {
            detail = "one of the numbers in the body is not a number";
        } else if (message.contains("Cannot deserialize value of type")) {
            detail = "one of the values in the body is not of the expected type";
        }
        // No body at all is a different complaint from a body that would not parse: the caller sent nothing, and the
        // answer says so and what the call needs, instead of a sentence about reading.
        if (message.contains("Required request body is missing")) {
            detail = "the request body is missing: this call needs a JSON body with the fields it documents "
                    + "(a settlement reference, a reason, or the values the endpoint asks for)";
        }
        if (field.find()) detail = detail + " (field: " + field.group(1) + ")";
        var pd = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, detail);
        pd.setProperty("code", "VALIDATION_FAILED");
        return pd;
    }

    /** A rejected body used to answer with a bare 400 and no clue which field was wrong. Every field error is now named. */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    ProblemDetail invalidBody(MethodArgumentNotValidException e) {
        // The field and what is wrong with it, never the framework's English sentence: the app says it in Arabic.
        List<Map<String, String>> errors = e.getBindingResult().getFieldErrors().stream()
                .map(f -> Map.of("field", f.getField(), "code", violationCode(f.getCode())))
                .toList();
        String named = errors.isEmpty() ? "" : errors.get(0).get("field") + " (" + errors.get(0).get("code") + ")";
        var pd = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST,
                named.isEmpty() ? "One or more fields are invalid" : "One or more fields are invalid: " + named);
        pd.setProperty("code", "VALIDATION_FAILED");
        pd.setProperty("errors", errors);
        return pd;
    }

    /** Validation on query parameters and path variables, where there is no body to bind. */
    @ExceptionHandler(ConstraintViolationException.class)
    ProblemDetail invalidParameter(ConstraintViolationException e) {
        var pd = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "One or more parameters are invalid");
        pd.setProperty("code", "VALIDATION_FAILED");
        List<Map<String, String>> errors = e.getConstraintViolations().stream()
                .map(v -> Map.of("field", v.getPropertyPath().toString(), "code", violationCode(v.getConstraintDescriptor().getAnnotation().annotationType().getSimpleName())))
                .toList();
        pd.setProperty("errors", errors);
        return pd;
    }

    /** Domain guards that throw a plain IllegalArgumentException were surfacing as 500; they are client errors. */
    @ExceptionHandler(IllegalArgumentException.class)
    ProblemDetail illegalArgument(IllegalArgumentException e) {
        return withCode(ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, String.valueOf(e.getMessage())), e.getMessage(), "BAD_REQUEST");
    }

    private static ProblemDetail problem(HttpStatus status, Exception e) {
        return withCode(ProblemDetail.forStatusAndDetail(status, e.getMessage()), e.getMessage(), codeFor(status));
    }

    /** A validation annotation said what is wrong; the app decides how to say it in the reader's language. */
    private static String violationCode(String annotation) {
        String name = annotation == null ? "" : annotation;
        return switch (name) {
            case "NotBlank", "NotNull", "NotEmpty" -> "REQUIRED";
            case "Size", "Length" -> "LENGTH";
            case "Positive", "PositiveOrZero", "Min", "Max", "DecimalMin", "DecimalMax" -> "RANGE";
            case "Email" -> "EMAIL";
            case "Pattern" -> "FORMAT";
            case "Past", "PastOrPresent", "Future", "FutureOrPresent" -> "DATE";
            default -> "INVALID";
        };
    }
}
