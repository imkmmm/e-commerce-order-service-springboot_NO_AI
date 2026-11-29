package com.example.orders.order;

import java.util.EnumSet;
import java.util.Set;

public enum OrderStatus {
    PENDING,
    PAID,
    SHIPPED,
    DELIVERED,
    CANCELLED;

    public boolean canTransitionTo(OrderStatus target) {
        if (this == target) {
            return true;
        }
        return switch (this) {
            case PENDING -> EnumSet.of(PAID, CANCELLED).contains(target);
            case PAID -> EnumSet.of(SHIPPED, CANCELLED).contains(target);
            case SHIPPED -> Set.of(DELIVERED).contains(target);
            case DELIVERED, CANCELLED -> false;
        };
    }
}
