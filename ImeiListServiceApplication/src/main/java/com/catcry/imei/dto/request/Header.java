package com.catcry.imei.dto.request;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * Request header object. Boxed types so a missing value stays null.
 * msisdn is not mapped: it is kept only for compatibility with older formats, so any value
 * (number, text, null) or no msisdn at all is accepted and ignored. Unknown fields are ignored.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public class Header {

    private String eventType;
    private String eventSource;
    private Long timeStamp;   // client send time, epoch ms (UTC)
    private String token;     // optional; the Authorization header is preferred

    public String getToken() {
        return token;
    }

    public void setToken(String token) {
        this.token = token;
    }

    public String getEventType() {
        return eventType;
    }

    public void setEventType(String eventType) {
        this.eventType = eventType;
    }

    public String getEventSource() {
        return eventSource;
    }

    public void setEventSource(String eventSource) {
        this.eventSource = eventSource;
    }

    public Long getTimeStamp() {
        return timeStamp;
    }

    public void setTimeStamp(Long timeStamp) {
        this.timeStamp = timeStamp;
    }

}
