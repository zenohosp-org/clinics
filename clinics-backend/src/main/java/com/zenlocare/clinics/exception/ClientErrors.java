package com.zenlocare.clinics.exception;

import org.springframework.beans.TypeMismatchException;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * Tells a client's mistake from a server failure, for the catch-all exception handler.
 *
 * <p>Spring MVC signals a request it cannot serve — a missing or malformed parameter or header, an unreadable
 * body, an unknown route, a wrong method or media type — with exceptions that already carry the right 4xx
 * status ({@link ErrorResponse}), plus two that do not ({@link HttpMessageNotReadableException},
 * {@link TypeMismatchException}). A catch-all {@code @ExceptionHandler(Exception.class)} that answers all of
 * them with 500 tells load balancers and alerts that the server is failing when it is the request that is
 * wrong, and hides real 500s among them. The handler asks {@link #statusOf} first and answers with that status
 * and {@link #messageOf}, logging at WARN without a stack trace.
 *
 * <p>ONE implementation for every ZenoHosp backend (canonical copy: ~/.zenohosp/shared/client-errors/).
 */
public final class ClientErrors {

    private ClientErrors() {
    }

    /** The 4xx status {@code ex} stands for, or {@code null} when it is not a client error. */
    public static HttpStatusCode statusOf(Throwable ex) {
        if (ex instanceof ErrorResponse response && response.getStatusCode().is4xxClientError()) {
            return response.getStatusCode();
        }
        if (ex instanceof HttpMessageNotReadableException || ex instanceof TypeMismatchException) {
            return HttpStatus.BAD_REQUEST;
        }
        return null;
    }

    /** A short message safe to show the caller; never echoes the request body or a stack trace. */
    public static String messageOf(Throwable ex) {
        if (ex instanceof MissingServletRequestParameterException missing) {
            return "Required parameter '" + missing.getParameterName() + "' is missing";
        }
        if (ex instanceof MissingRequestHeaderException missing) {
            return "Required header '" + missing.getHeaderName() + "' is missing";
        }
        if (ex instanceof TypeMismatchException mismatch) {
            String name = mismatch.getPropertyName() != null ? mismatch.getPropertyName() : "value";
            return "Invalid value for '" + name + "'";
        }
        if (ex instanceof HttpMessageNotReadableException) {
            return "Request body is missing or malformed";
        }
        if (ex instanceof NoResourceFoundException) {
            return "Not found";
        }
        HttpStatusCode status = statusOf(ex);
        HttpStatus known = status == null ? null : HttpStatus.resolve(status.value());
        return known != null ? known.getReasonPhrase() : "Bad request";
    }
}
