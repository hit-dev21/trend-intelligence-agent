package com.trendintelligence.common.exception;

import com.trendintelligence.agent.ai.AiClientException;
import com.trendintelligence.browser.BrowserException;
import com.trendintelligence.browser.UrlNotAllowedException;
import com.trendintelligence.browser.session.SessionNotFoundException;
import com.trendintelligence.browser.session.SessionStateException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

import java.util.stream.Collectors;

/**
 * Turns exceptions into RFC 9457 "problem detail" JSON responses.
 * Clients get a fixed, safe message; technical details stay in the logs.
 * Standard Spring MVC errors (malformed JSON, wrong method, ...) are handled by the parent class.
 */
@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(UrlNotAllowedException.class)
    public ProblemDetail handleUrlNotAllowed(UrlNotAllowedException ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, ex.getMessage());
    }

    @ExceptionHandler(BrowserException.class)
    public ProblemDetail handleBrowser(BrowserException ex) {
        BrowserException.Reason reason = ex.reason();
        if (reason == BrowserException.Reason.BROWSER_UNAVAILABLE) {
            log.error("Browser unavailable", ex);
        } else {
            log.warn("Browser inspection failed: {} ({})", reason,
                    ex.getCause() == null ? "no cause" : ex.getCause().getMessage());
        }
        return ProblemDetail.forStatusAndDetail(reason.status(), reason.clientMessage());
    }

    @ExceptionHandler(SessionNotFoundException.class)
    public ProblemDetail handleSessionNotFound(SessionNotFoundException ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, ex.getMessage());
    }

    @ExceptionHandler(SessionStateException.class)
    public ProblemDetail handleSessionState(SessionStateException ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, ex.getMessage());
    }

    @ExceptionHandler(AiClientException.class)
    public ProblemDetail handleAiClient(AiClientException ex) {
        log.warn("AI provider call failed: {}", ex.getMessage(), ex.getCause());
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, ex.getMessage());
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        String detail = ex.getBindingResult().getFieldErrors().stream()
                .map(error -> error.getDefaultMessage())
                .sorted()
                .collect(Collectors.joining("; "));
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, detail);
        return handleExceptionInternal(ex, problem, headers, HttpStatus.BAD_REQUEST, request);
    }
}
