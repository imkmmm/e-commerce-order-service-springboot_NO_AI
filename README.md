# E-Commerce Order & Product Service

Production-ready REST microservice built with **Java 21**, **Spring Boot 4.1**, **Spring Data JPA**, **Flyway**, **PostgreSQL**, and **Prometheus / Actuator observability** — designed for GitOps deployment on a bare-metal **Proxmox + k3s** Kubernetes homelab (`orders.proxc.online`).

---

## Architecture & Engineering Highlights

- **Clean Domain Separation:** Client-facing Java `record` DTOs (`CreateProductRequest`, `CreateOrderRequest`, `ProductResponse`, `OrderResponse`) are strictly decoupled from JPA `@Entity` models (`Product`, `Order`, `OrderItem`) and HTTP transport concerns (`open-in-view=false`).
- **Schema Governance with Flyway:** Deterministic SQL migrations (`V1__init_schema.sql`, `V2__seed_products.sql`) own database state; Hibernate runs in `validate` mode.
- **Transactional Stock & Price Snapshots:**
  - Optimistic locking (`@Version`) on `Product` prevents lost-update race conditions under concurrent order bursts.
  - Duplicate `productId` entries within a single order payload are consolidated automatically.
  - `OrderItem` snapshots `productName` and `unitPrice` (`BigDecimal`) at purchase time so subsequent catalog price updates never mutate historical orders.
  - Order state machine (`PENDING` → `PAID` → `SHIPPED` → `DELIVERED`, or `CANCELLED`) enforces valid transitions and automatically restores deducted inventory when cancelled.
- **Consistent RFC-Style Error Contract:** `@RestControllerAdvice` (`GlobalExceptionHandler`) maps validation (`400`), malformed JSON / path type mismatches (`400`), missing entities (`404`), method mismatches (`405`), and stock/SKU/state conflicts (`409`) to a uniform `ErrorResponse` without leaking internal stack traces.
- **Cloud-Native Observability & Container Hardening:**
  - Kubernetes `/actuator/health/liveness` & `/actuator/health/readiness` probes + `/actuator/prometheus` metrics (`ecommerce_orders_placed_total`, `ecommerce_orders_cancelled_total`).
  - Multi-stage Alpine `Dockerfile` running as non-root UID/GID `1000:1000`, `readOnlyRootFilesystem: true`, dropped capabilities, and ready-to-sync ArgoCD + CloudNativePG manifests in [`k8s/`](./k8s).

---

## API Reference

### Products (`/api/products`)

| Method | Path | Status | Description |
|--------|------|--------|-------------|
| `GET` | `/api/products?q={term}` | `200 OK` | List catalog products (optional case-insensitive name/SKU search) |
| `GET` | `/api/products/{id}` | `200 OK` / `404` | Retrieve a single product by ID |
| `POST` | `/api/products` | `201 Created` / `409` | Create a product (auto-generates SKU if omitted) |
| `PUT` | `/api/products/{id}` | `200 OK` / `404` | Update product details, price, and stock |
| `DELETE` | `/api/products/{id}` | `204 No Content` / `409` | Delete unreferenced product (`409` if linked to orders) |

### Orders (`/api/orders`)

| Method | Path | Status | Description |
|--------|------|--------|-------------|
| `GET` | `/api/orders?status={STATUS}` | `200 OK` | List orders (optional filter: `PENDING`, `PAID`, `SHIPPED`, `DELIVERED`, `CANCELLED`) |
| `GET` | `/api/orders/{id}` | `200 OK` / `404` | Fetch order with line items & computed `BigDecimal` total |
| `POST` | `/api/orders` | `201 Created` / `409` | Place order, validate & deduct product stock atomically |
| `PATCH` | `/api/orders/{id}/status` | `200 OK` / `409` | Transition order status (restores stock when `CANCELLED`) |

### Operations & Observability

| Endpoint | Purpose |
|----------|---------|
| `GET /actuator/health/liveness` | Kubernetes liveness probe |
| `GET /actuator/health/readiness` | Kubernetes readiness probe |
| `GET /actuator/prometheus` | Prometheus metrics scrape target (`ServiceMonitor`) |

---

## Quick Start

### 1. Run Locally (Zero External Dependencies — H2 PostgreSQL Mode)

```bash
./mvnw spring-boot:run -Dspring-boot.run.profiles=local
```

### 2. Run Full Stack with PostgreSQL 16 (Docker Compose)

```bash
docker compose up --build -d
```

### 3. Run Automated Integration Tests

```bash
./mvnw verify
```

---

## Example Requests

```bash
# List seeded products
curl -s http://localhost:8080/api/products | jq

# Create a product
curl -s -X POST http://localhost:8080/api/products \
  -H "Content-Type: application/json" \
  -d '{
    "sku": "NIC-INTEL-I226",
    "name": "Intel i226-V Dual 2.5GbE PCIe NIC",
    "description": "Low-power dual 2.5GbE adapter for OPNsense / Proxmox nodes",
    "price": 49.99,
    "stockQuantity": 25
  }' | jq

# Place an order
curl -s -X POST http://localhost:8080/api/orders \
  -H "Content-Type: application/json" \
  -d '{
    "customerEmail": "admin@proxc.online",
    "items": [
      { "productId": 1, "quantity": 2 },
      { "productId": 4, "quantity": 1 }
    ]
  }' | jq

# Mark order as PAID
curl -s -X PATCH http://localhost:8080/api/orders/1/status \
  -H "Content-Type: application/json" \
  -d '{ "status": "PAID" }' | jq
```

---

## Kubernetes (k3s + ArgoCD + CloudNativePG) Deployment

Manifests in [`k8s/`](./k8s) deploy:
1. A **CloudNativePG** PostgreSQL cluster (`orders-db`) backed by `local-path` NVMe/SSD storage.
2. Two hardened replicas of `ecommerce-order-service` with non-root security context, read-only root filesystem, and Actuator probes.
3. Community `ingress-nginx` routing for `orders.proxc.online` with `limit-rps` and `limit-connections` protection.
4. A `ServiceMonitor` for `kube-prometheus-stack` to scrape `/actuator/prometheus` every 15s.

```bash
kubectl apply -f k8s/argocd-application.yaml
```
