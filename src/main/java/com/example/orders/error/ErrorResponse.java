package com.example.orders.error;

import java.time.Instant;
import java.util.List;

public record ErrorResponse(
        int status,
        String message,
        List<String> errors,
        Instant timestamp
) {
    public ErrorResponse(int status, String message, List<String> errors) {
        this(status, message, errors, Instant.now());
    }
}
