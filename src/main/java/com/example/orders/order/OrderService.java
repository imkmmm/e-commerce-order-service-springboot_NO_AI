package com.example.orders.order;

import com.example.orders.error.ResourceNotFoundException;
import com.example.orders.product.Product;
import com.example.orders.product.ProductService;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class OrderService {

    private static final String DEFAULT_CUSTOMER_EMAIL = "guest@proxc.online";

    private final OrderRepository orderRepository;
    private final ProductService productService;
    private final Counter ordersCreatedCounter;
    private final Counter ordersCancelledCounter;

    public OrderService(
            OrderRepository orderRepository,
            ProductService productService,
            MeterRegistry meterRegistry
    ) {
        this.orderRepository = orderRepository;
        this.productService = productService;
        this.ordersCreatedCounter = Counter.builder("ecommerce.orders.placed")
                .description("Total number of e-commerce orders successfully placed")
                .register(meterRegistry);
        this.ordersCancelledCounter = Counter.builder("ecommerce.orders.cancelled")
                .description("Total number of e-commerce orders cancelled and refunded to stock")
                .register(meterRegistry);
    }

    @Transactional(readOnly = true)
    public List<OrderResponse> findAll(OrderStatus status) {
        List<Order> orders = (status == null)
                ? orderRepository.findAllByOrderByIdDesc()
                : orderRepository.findByStatusOrderByIdDesc(status);

        return orders.stream()
                .map(OrderResponse::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public OrderResponse findById(Long id) {
        Order order = orderRepository.findWithItemsById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found with id: " + id));
        return OrderResponse.from(order);
    }

    @Transactional
    public OrderResponse createOrder(CreateOrderRequest request) {
        String email = (request.customerEmail() == null || request.customerEmail().isBlank())
                ? DEFAULT_CUSTOMER_EMAIL
                : request.customerEmail().trim();

        // Consolidate duplicate product IDs in the same request while preserving item order
        Map<Long, Integer> consolidatedQuantities = new LinkedHashMap<>();
        for (OrderItemRequest itemRequest : request.items()) {
            consolidatedQuantities.merge(itemRequest.productId(), itemRequest.quantity(), Integer::sum);
        }

        Order order = new Order(email);
        for (Map.Entry<Long, Integer> entry : consolidatedQuantities.entrySet()) {
            Product product = productService.getEntityById(entry.getKey());
            int quantity = entry.getValue();
            product.deductStock(quantity);
            order.addItem(new OrderItem(product, quantity));
        }

        Order saved = orderRepository.saveAndFlush(order);
        ordersCreatedCounter.increment();
        return OrderResponse.from(saved);
    }

    @Transactional
    public OrderResponse updateStatus(Long id, UpdateOrderStatusRequest request) {
        Order order = orderRepository.findWithItemsById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found with id: " + id));

        OrderStatus previousStatus = order.getStatus();
        OrderStatus nextStatus = request.status();

        if (previousStatus == nextStatus) {
            return OrderResponse.from(order);
        }

        order.transitionTo(nextStatus);

        if (nextStatus == OrderStatus.CANCELLED) {
            for (OrderItem item : order.getItems()) {
                item.getProduct().restoreStock(item.getQuantity());
            }
            ordersCancelledCounter.increment();
        }

        Order saved = orderRepository.saveAndFlush(order);
        return OrderResponse.from(saved);
    }
}
