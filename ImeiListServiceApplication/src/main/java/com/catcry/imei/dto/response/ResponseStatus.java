package com.catcry.imei.dto.response;

/**
 * Status values of /api/v1/imei/receive.
 * <p>
 * {@code received} = true means the event was received, whatever the result: responseCode is "0"
 * and the HTTP status is always 200 (an acknowledgement). The result is reported in responseDesc
 * as {@code <code> - <conversationId> - <status>}, where {@code code} is the result code below.
 * <p>
 * Only authentication (token) and rate-limit/quota rejections are not received: the request is
 * refused before the event is read, and responseCode and the HTTP status are both {@code code}.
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

    private final int code;
    private final boolean received;

    ResponseStatus(int code, boolean received) {
        this.code = code;
        this.received = received;
    }

    /** Result code, written as the first part of responseDesc (e.g. 400 for CHECKSUM_MISMATCH). */
    public int code() {
        return code;
    }

    /** HTTP status of the response: 200 for every received event, otherwise the result code. */
    public int httpStatus() {
        return received ? 200 : code;
    }

    public boolean received() {
        return received;
    }
}
