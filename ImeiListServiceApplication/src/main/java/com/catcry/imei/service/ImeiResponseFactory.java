package com.catcry.imei.service;

import com.catcry.imei.dto.response.ImeiResponse;
import com.catcry.imei.dto.response.ResponseStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;

import java.util.regex.Pattern;

/** Builds the two-field response of /api/v1/imei/receive (ICD v1.3, section 7). */
@Component
public class ImeiResponseFactory {

    /** Canonical 36-character UUID form, e.g. 3f2a1b9c-7d4e-4a10-9b2f-6c8e1d5a7b3c */
    private static final Pattern UUID_PATTERN = Pattern.compile(
            "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");

    /** Event ID form: EV-<epoch ms>-<part>-<part>, e.g. EV-1796914105630-2YQKFBV9-L4191LRLV59WV */
    private static final Pattern EVENT_ID_PATTERN = Pattern.compile(
            "^EV-[0-9]{13}-[0-9A-Za-z]{1,32}-[0-9A-Za-z]{1,32}$");

    public static boolean isValidConversationId(String conversationId) {
        return conversationId != null
                && (UUID_PATTERN.matcher(conversationId).matches()
                || EVENT_ID_PATTERN.matcher(conversationId).matches());
    }

    public ImeiResponse body(ResponseStatus status, String conversationId) {
        String code = status.received() ? "0" : String.valueOf(status.code());
        String id = isValidConversationId(conversationId) ? conversationId : "-";
        return new ImeiResponse(code, status.code() + " - " + id + " - " + status.name());
    }

    public ResponseEntity<ImeiResponse> entity(ResponseStatus status, String conversationId) {
        recordResult(status);
        return ResponseEntity.status(status.httpStatus()).body(body(status, conversationId));
    }

    /** Request attribute holding the result status, written to the audit and request logs. */
    public static final String RESULT_ATTRIBUTE = "auditResult";

    private static void recordResult(ResponseStatus status) {
        RequestAttributes attrs = RequestContextHolder.getRequestAttributes();
        if (attrs != null) {
            attrs.setAttribute(RESULT_ATTRIBUTE, status.name(), RequestAttributes.SCOPE_REQUEST);
        }
    }

    /** Plain JSON for places that write the body directly (servlet filters). */
    public String json(ResponseStatus status, String conversationId) {
        ImeiResponse r = body(status, conversationId);
        // Values contain only [0-9A-Za-z_ -], so no escaping is needed.
        return "{\"responseCode\":\"" + r.responseCode()
                + "\",\"responseDesc\":\"" + r.responseDesc() + "\"}";
    }
}
