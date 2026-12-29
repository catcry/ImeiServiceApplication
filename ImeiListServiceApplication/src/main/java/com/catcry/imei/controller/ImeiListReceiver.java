package com.catcry.imei.controller;

import com.catcry.imei.audit.ApiAuditFilter;
import com.catcry.imei.dto.request.Header;
import com.catcry.imei.dto.request.RequestEnvelope;
import com.catcry.imei.dto.request.RequestItem;
import com.catcry.imei.dto.response.ImeiResponse;
import com.catcry.imei.dto.response.ResponseStatus;
import com.catcry.imei.service.ImeiChecksumService;
import com.catcry.imei.service.ImeiFileStorageService;
import com.catcry.imei.service.ImeiPayloadParser;
import com.catcry.imei.service.ImeiResponseFactory;
import com.catcry.imei.service.TokenService;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.catcry.imei.dto.response.ResponseStatus.*;

@RestController
@RequestMapping("/api/v1/imei")
public class ImeiListReceiver {

    private static final Logger log = LoggerFactory.getLogger(ImeiListReceiver.class);
    private static final Set<String> ALLOWED_OPERATIONS = Set.of("ADD", "DELETE");

    private final int maxBatchSize;
    private final Set<String> allowedEventTypes;
    private final TokenService tokenService;
    private final ImeiPayloadParser payloadParser;
    private final ImeiChecksumService checksumService;
    private final ImeiResponseFactory responseFactory;
    private final ImeiFileStorageService fileStorageService;

    public ImeiListReceiver(TokenService tokenService,
                            ImeiPayloadParser payloadParser,
                            ImeiChecksumService checksumService,
                            ImeiResponseFactory responseFactory,
                            ImeiFileStorageService fileStorageService,
                            @Value("${imei.batch.max-size}") int maxBatchSize,
                            @Value("${imei.header.allowed-event-types}") List<String> allowedEventTypes) {
        this.tokenService = tokenService;
        this.payloadParser = payloadParser;
        this.checksumService = checksumService;
        this.responseFactory = responseFactory;
        this.fileStorageService = fileStorageService;
        this.maxBatchSize = maxBatchSize;
        this.allowedEventTypes = allowedEventTypes.stream().map(String::trim)
                .filter(t -> !t.isEmpty()).collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    /**
     * Checks follow ICD v1.3, section 6. The rate limit (check 1) runs earlier, in RateLimitFilter.
     *
     * controlHeader/header problems do not stop processing: the payload is still validated and,
     * if it is valid, the IMEI list is stored. The response is then still 400 MISSING_REQUEST.
     * For all other checks the first failed check stops processing and nothing is stored.
     */
    @PostMapping(value = "/receive", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ImeiResponse> receive(@RequestBody(required = false) RequestEnvelope envelope,
                                                HttpServletRequest req) {

        RequestItem item = (envelope != null && envelope.getRequest() != null
                && !envelope.getRequest().isEmpty()) ? envelope.getRequest().get(0) : null;
        String conversationId = (item != null && item.getControlHeader() != null)
                ? item.getControlHeader().getConversationId() : null;

        req.setAttribute("auditConversationId", conversationId);

        try {
            // 2. Token (Authorization header first, then header.token in the body)
            String user = tokenService.validate(extractToken(req, item != null ? item.getHeader() : null));
            if (user == null) {
                return reject(TOKEN_INVALID, conversationId, "missing, invalid or expired token");
            }
            req.setAttribute("auditUser", user);

            if (item == null) {
                return reject(MISSING_REQUEST, null, "missing 'request' array");
            }

            // 3. conversationId and header fields: remembered, reported after the payload is handled
            String headerProblem = !ImeiResponseFactory.isValidConversationId(conversationId)
                    ? "controlHeader.conversationId is missing or not a valid UUID or EV- event ID"
                    : headerProblem(item.getHeader());

            Map<String, String> payload = payloadParser.toMap(item.getPayload());
            String batchId = payload.get("batchId");
            req.setAttribute("auditBatchId", batchId);

            // 4-9. Payload checks; on success the list is stored
            PayloadCheck check = validatePayload(payload);
            req.setAttribute(ApiAuditFilter.STORED_ATTRIBUTE, false);
            if (check.status() == SUCCESS) {
                // TODO (database step): duplicate detection.
                //    - same batchId + same checksum already stored -> DUPLICATE_IGNORED
                //    - same batchId + different checksum           -> IDEMPOTENCY_MISMATCH
                //    Until then, every valid request is treated as new.
                // The checksum is checked on the IMEIs as sent; only the first 14 digits are stored.
                fileStorageService.save(payload.get("operation"), batchId,
                        payloadParser.toStoredForm(check.imeis()));
                req.setAttribute(ApiAuditFilter.STORED_ATTRIBUTE, true);
            }

            if (headerProblem != null) {
                String stored = check.status() == SUCCESS
                        ? "payload valid, IMEI list stored"
                        : "payload not stored (" + check.status() + ": " + check.detail() + ")";
                return reject(MISSING_REQUEST, conversationId, headerProblem + "; " + stored);
            }
            if (check.status() != SUCCESS) {
                return reject(check.status(), conversationId, check.detail());
            }
            return responseFactory.entity(SUCCESS, conversationId);

        } catch (RuntimeException e) {
            log.error("Unexpected error, conversationId={}", conversationId, e);
            return responseFactory.entity(INTERNAL_SERVER_ERROR, conversationId);
        }
    }

    private record PayloadCheck(ResponseStatus status, String detail, List<String> imeis) {
        static PayloadCheck fail(ResponseStatus status, String detail) {
            return new PayloadCheck(status, detail, null);
        }
    }

    /** ICD v1.3, section 6, checks 4-9. The first failed check is returned. */
    private PayloadCheck validatePayload(Map<String, String> payload) {
        // 4. Operation. A missing or empty operation is treated as ADD.
        String operation = payload.get("operation");
        if (isBlank(operation)) {
            operation = "ADD";
            payload.put("operation", operation);   // also used for the stored file name
        }
        if (!ALLOWED_OPERATIONS.contains(operation)) {
            return PayloadCheck.fail(INVALID_OPERATION, "operation must be ADD or DELETE");
        }

        // 5. DELETE is not implemented yet (validated for operation only)
        if ("DELETE".equals(operation)) {
            return PayloadCheck.fail(NOT_IMPLEMENTED, "DELETE is under construction");
        }

        // Required payload fields with no dedicated status code
        if (isBlank(payload.get("batchId")) || isBlank(payload.get("effectiveDate"))) {
            return PayloadCheck.fail(MISSING_REQUEST, "batchId and effectiveDate are required");
        }

        // 6. IMEI list can be parsed and contains valid IMEIs
        List<String> imeis;
        try {
            imeis = payloadParser.parseImeiList(payload.get("imei_list"));
        } catch (IllegalArgumentException e) {
            return PayloadCheck.fail(INVALID_IMEI_LIST, e.getMessage());
        }

        // 7. Batch size limit
        if (imeis.size() > maxBatchSize) {
            return PayloadCheck.fail(BATCH_SIZE_EXCEEDED,
                    "max " + maxBatchSize + " IMEIs, received " + imeis.size());
        }

        // 8. qty is a positive integer and equals the number of IMEIs
        int qty;
        try {
            qty = Integer.parseInt(payload.getOrDefault("qty", "").trim());
        } catch (NumberFormatException e) {
            return PayloadCheck.fail(QTY_INVALID, "qty is not an integer");
        }
        if (qty <= 0) {
            return PayloadCheck.fail(QTY_INVALID, "qty must be positive");
        }
        if (qty != imeis.size()) {
            return PayloadCheck.fail(QTY_MISMATCH, "qty=" + qty + ", imei_list has " + imeis.size());
        }

        // 9. Checksum
        if (!checksumService.matches(imeis, payload.get("imeiListChecksum"))) {
            return PayloadCheck.fail(CHECKSUM_MISMATCH, "calculated SHA-256 does not match imeiListChecksum");
        }

        return new PayloadCheck(SUCCESS, null, imeis);
    }

    private ResponseEntity<ImeiResponse> reject(ResponseStatus status, String conversationId, String detail) {
        log.info("Rejected: status={} conversationId={} detail={}", status, conversationId, detail);
        return responseFactory.entity(status, conversationId);
    }

    /** eventType, eventSource and timeStamp are required. msisdn is not checked: any value, or none, is accepted. */
    private String headerProblem(Header header) {
        if (header == null) return "header is missing";
        if (isBlank(header.getEventType())) return "header.eventType is missing";
        if (!allowedEventTypes.contains(header.getEventType()))
            return "header.eventType '" + header.getEventType() + "' is not one of " + allowedEventTypes;
        if (isBlank(header.getEventSource())) return "header.eventSource is missing";
        if (header.getTimeStamp() == null) return "header.timeStamp is missing";
        return null;
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    private String extractToken(HttpServletRequest req, Header header) {
        String auth = req.getHeader("Authorization");
        if (auth != null && auth.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return auth.substring(7).trim();
        }
        return header != null ? header.getToken() : null;
    }
}
