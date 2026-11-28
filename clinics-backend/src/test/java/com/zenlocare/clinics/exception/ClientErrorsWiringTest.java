package com.zenlocare.clinics.exception;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.mock.http.MockHttpInputMessage;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The catch-all answers a request the framework cannot serve with its 4xx, and a real failure with 500. */
class ClientErrorsWiringTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @Test
    void frameworkClientErrorsAreFourHundreds_realFailuresStayFiveHundred() {
        assertEquals(HttpStatus.BAD_REQUEST.value(), handler.handleGeneric(
                new MissingServletRequestParameterException("hospitalId", "UUID")).getStatusCode().value());
        assertEquals(HttpStatus.BAD_REQUEST.value(), handler.handleGeneric(
                new HttpMessageNotReadableException("bad json", new MockHttpInputMessage(new byte[0]))).getStatusCode().value());
        assertEquals(HttpStatus.NOT_FOUND.value(), handler.handleGeneric(
                new NoResourceFoundException(HttpMethod.GET, "api/nope")).getStatusCode().value());
        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR.value(), handler.handleGeneric(
                new NullPointerException()).getStatusCode().value());
    }
}
