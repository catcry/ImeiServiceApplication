package com.catcry.imei.service;

import com.catcry.imei.dto.request.PayloadItem;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

@Service
public class ImeiPayloadParser {

    /**
     * Each IMEI must be 14 to 16 digits: the 14-digit IMEI body, optionally followed by a check
     * digit (15 digits) or a software version (16 digits, IMEISV).
     */
    private static final Pattern IMEI_PATTERN = Pattern.compile("^\\d{14,16}$");

    /** Number of leading digits that are stored (the IMEI body, without check or version digits). */
    public static final int STORED_IMEI_LENGTH = 14;

    private final ObjectMapper objectMapper = new ObjectMapper();

    /** Converts [{a:"operation", v:"ADD"}, ...] into a map {operation=ADD, ...} */
    public Map<String, String> toMap(List<PayloadItem> payload) {
        Map<String, String> map = new HashMap<>();
        if (payload != null) {
            for (PayloadItem item : payload) {
                if (item != null && item.getA() != null) {
                    map.put(item.getA(), item.getV());
                }
            }
        }
        return map;
    }

    /**
     * imei_list is a JSON array serialized inside a JSON string, so it is parsed a second time.
     * Throws IllegalArgumentException if it is missing, malformed, empty, or has an invalid IMEI.
     */
    public List<String> parseImeiList(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("imei_list is missing");
        }
        List<String> imeis;
        try {
            imeis = objectMapper.readValue(raw, new TypeReference<List<String>>() {});
        } catch (IOException e) {
            throw new IllegalArgumentException("imei_list must be a JSON array of strings");
        }
        if (imeis == null || imeis.isEmpty()) {
            throw new IllegalArgumentException("imei_list is empty");
        }
        for (int i = 0; i < imeis.size(); i++) {
            String imei = imeis.get(i);
            if (imei == null || !IMEI_PATTERN.matcher(imei).matches()) {
                throw new IllegalArgumentException("imei_list[" + i + "] is not a 14- to 16-digit IMEI");
            }
        }
        return imeis;
    }

    /** The form written to the CSV file: the first 14 digits of each IMEI, in the same order. */
    public List<String> toStoredForm(List<String> imeis) {
        return imeis.stream().map(imei -> imei.substring(0, STORED_IMEI_LENGTH)).toList();
    }
}
