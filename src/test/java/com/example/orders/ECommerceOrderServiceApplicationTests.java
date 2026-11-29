package com.example.orders;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@ActiveProfiles("test")
class ECommerceOrderServiceApplicationTests {

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private ObjectMapper objectMapper;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        this.mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    @Test
    void healthAndPrometheusEndpointsAreExposed() throws Exception {
        mockMvc.perform(get("/hello"))
                .andExpect(status().isOk())
                .andExpect(content().string("Hello from Spring Boot app!"));

        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));

        mockMvc.perform(get("/actuator/health/liveness"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));

        mockMvc.perform(get("/actuator/health/readiness"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));

        mockMvc.perform(get("/actuator/prometheus"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("ecommerce_orders_placed_total")));
    }

    @Test
    void flywaySeedsCatalogAndSupportsSearchAndCrud() throws Exception {
        // Seeded catalog exists
        mockMvc.perform(get("/api/products"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(greaterThanOrEqualTo(6))))
                .andExpect(jsonPath("$[0].sku").value("KB-MECH-001"));

        // Search filter works
        mockMvc.perform(get("/api/products").param("q", "OptiPlex"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].sku").value("NODE-OPT-3070"));

        // Create new product (minimal backwards-compatible payload + auto-SKU)
        MvcResult createResult = mockMvc.perform(post("/api/products")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "sku": "UPS-APC-1500",
                                  "name": "APC Smart-UPS 1500VA",
                                  "description": "Pure sine wave UPS for Proxmox cluster protection",
                                  "price": 349.50,
                                  "stockQuantity": 5
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.sku").value("UPS-APC-1500"))
                .andExpect(jsonPath("$.stockQuantity").value(5))
                .andReturn();

        JsonNode created = objectMapper.readTree(createResult.getResponse().getContentAsString());
        long productId = created.get("id").asLong();

        // Duplicate SKU returns 409 Conflict
        mockMvc.perform(post("/api/products")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "sku": "ups-apc-1500",
                                  "name": "Duplicate UPS",
                                  "price": 100.00
                                }
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409));

        // Update product
        mockMvc.perform(put("/api/products/{id}", productId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "APC Smart-UPS 1500VA Rackmount",
                                  "description": "Updated rackmount model",
                                  "price": 379.00,
                                  "stockQuantity": 10
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.price").value(379.00))
                .andExpect(jsonPath("$.stockQuantity").value(10));

        // Delete unreferenced product
        mockMvc.perform(delete("/api/products/{id}", productId))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/api/products/{id}", productId))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404));
    }

    @Test
    void orderLifecycleDeductsAndRestoresStockAndSnapshotsPrices() throws Exception {
        // Create dedicated product for isolated order math & stock checks
        MvcResult prodRes = mockMvc.perform(post("/api/products")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "sku": "NVME-2TB-PRO",
                                  "name": "2TB Enterprise NVMe SSD",
                                  "price": 150.00,
                                  "stockQuantity": 10
                                }
                                """))
                .andExpect(status().isCreated())
                .andReturn();

        long productId = objectMapper.readTree(prodRes.getResponse().getContentAsString()).get("id").asLong();

        // Place order with duplicate product lines (2 + 1 = 3 units @ 150.00 = 450.00)
        MvcResult orderRes = mockMvc.perform(post("/api/orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "customerEmail": "buyer@proxc.online",
                                  "items": [
                                    { "productId": %d, "quantity": 2 },
                                    { "productId": %d, "quantity": 1 }
                                  ]
                                }
                                """.formatted(productId, productId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].quantity").value(3))
                .andExpect(jsonPath("$.total").value(450.00))
                .andReturn();

        long orderId = objectMapper.readTree(orderRes.getResponse().getContentAsString()).get("id").asLong();

        // Verify stock dropped from 10 -> 7
        mockMvc.perform(get("/api/products/{id}", productId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.stockQuantity").value(7));

        // Ordering more than available stock returns 409 Conflict
        mockMvc.perform(post("/api/orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "customerEmail": "buyer@proxc.online",
                                  "items": [
                                    { "productId": %d, "quantity": 99 }
                                  ]
                                }
                                """.formatted(productId)))
                .andExpect(status().isConflict());

        // Changing product price later must NOT mutate historical order total
        mockMvc.perform(put("/api/products/{id}", productId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "2TB Enterprise NVMe SSD",
                                  "price": 225.00,
                                  "stockQuantity": 7
                                }
                                """))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/orders/{id}", orderId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(450.00))
                .andExpect(jsonPath("$.items[0].unitPrice").value(150.00));

        // Deleting a product referenced by an order returns 409 Conflict
        mockMvc.perform(delete("/api/products/{id}", productId))
                .andExpect(status().isConflict());

        // Transition PENDING -> PAID -> CANCELLED and verify stock restores from 7 -> 10
        mockMvc.perform(patch("/api/orders/{id}/status", orderId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "status": "PAID" }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PAID"));

        mockMvc.perform(patch("/api/orders/{id}/status", orderId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "status": "CANCELLED" }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        mockMvc.perform(get("/api/products/{id}", productId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.stockQuantity").value(10));

        // Invalid transition CANCELLED -> SHIPPED returns 409 Conflict
        mockMvc.perform(patch("/api/orders/{id}/status", orderId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "status": "SHIPPED" }
                                """))
                .andExpect(status().isConflict());
    }

    @Test
    void errorHandlingReturnsConsistentJsonFor400And404() throws Exception {
        // Non-numeric path variable returns 400 (fixing Day 6 catch-all 500 gap)
        mockMvc.perform(get("/api/products/abc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));

        // Validation error returns field-level messages
        mockMvc.perform(post("/api/products")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "name": "", "price": -5 }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.errors", not(empty())));

        // Malformed JSON returns 400 without internal parser leak
        mockMvc.perform(post("/api/orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{ broken-json "))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Malformed request body"));
    }
}
