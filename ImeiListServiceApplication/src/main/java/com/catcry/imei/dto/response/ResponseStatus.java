package com.catcry.imei.dto.response;

/**
 * Status values of /api/v1/imei/receive.
 * {@code received} = true means responseCode is "0": the event was received, whatever the result.
 * Only authentication (token) and rate-limit/quota rejections return the HTTP status code instead,
 * because in those cases the request is refused before the event is read.
 */
public enum ResponseStatus {

    // Event received: responseCode is "0"
    SUCCESS(200, true),
    DUPLICATE_IGNORED(200, true),
    MISSING_REQUEST(400, true),
    INVALID_OPERATION(400, true),
    INVALID_IMEI_LIST(400, true),
    QTY_INVALID(400, true),
    QTY_MISMATCH(400, true),
    CHECKSUM_MISMATCH(400, true),
    IDEMPOTENCY_MISMATCH(409, true),
    BATCH_SIZE_EXCEEDED(413, true),
    INTERNAL_SERVER_ERROR(500, true),
    NOT_IMPLEMENTED(501, true),

    // Event not received (authentication / rate limit): responseCode is the HTTP status code
    TOKEN_INVALID(401, false),
    RATE_LIMITED(429, false),
    QUOTA_EXCEEDED(429, false);

    private final int httpStatus;
    private final boolean received;

    ResponseStatus(int httpStatus, boolean received) {
        this.httpStatus = httpStatus;
        this.received = received;
    }

    public int httpStatus() {
        return httpStatus;
    }

    public boolean received() {
        return received;
    }
}
