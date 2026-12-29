package com.catcry.imei.dto.response;

/**
 * Response body of /api/v1/imei/receive (ICD v1.3, section 7).
 *
 * @param responseCode "0" if the event was received, otherwise the HTTP status code as a string
 * @param responseDesc "&lt;HTTP status&gt; - &lt;conversationId or -&gt; - &lt;status&gt;"
 */
public record ImeiResponse(String responseCode, String responseDesc) {}
