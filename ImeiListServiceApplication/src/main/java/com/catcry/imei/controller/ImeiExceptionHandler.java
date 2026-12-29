package com.catcry.imei.controller;

import com.catcry.imei.dto.response.ImeiResponse;
import com.catcry.imei.service.ImeiResponseFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import static com.catcry.imei.dto.response.ResponseStatus.MISSING_REQUEST;

/**
 * Errors raised before ImeiListReceiver runs (unreadable JSON, wrong content type) get the ICD body
 * instead of Spring's default error page. The body could not be read, so there is no conversationId.
 */
@RestControllerAdvice
public class ImeiExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ImeiExceptionHandler.class);

    private final ImeiResponseFactory responseFactory;

    public ImeiExceptionHandler(ImeiResponseFactory responseFactory) {
        this.responseFactory = responseFactory;
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, HttpMediaTypeNotSupportedException.class})
    public ResponseEntity<ImeiResponse> unreadable(Exception e) {
        log.info("Rejected: status=MISSING_REQUEST detail={}", e.getMessage());
        return responseFactory.entity(MISSING_REQUEST, null);
    }
}
