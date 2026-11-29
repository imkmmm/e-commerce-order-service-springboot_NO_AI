package com.example.orders.order;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

import java.util.List;

public record CreateOrderRequest(
        @Email @Size(max = 255) String customerEmail,
        @NotEmpty List<@Valid OrderItemRequest> items
) {
}
