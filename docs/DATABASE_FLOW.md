# MedChoice Database Architecture & Flow

All three RDBMS-backed microservices strictly follow **database-per-service** isolation on **PostgreSQL**, using **Liquibase** migrations targeting schema **`dev`** (`spring.liquibase.default-schema=dev`, `spring.liquibase.liquibase-schema=dev`, `hibernate.default_schema=dev`).

---

## 1. Databases & Ownership

| Service | Database | Schema | Tables (`dev.*`) |
| --- | --- | --- | --- |
| Identity & Partner | `ph_identity_partner_db` | `dev` | `partners`, `users`, `refresh_tokens`, `outbox_events`, `idempotency_keys`, `audit_logs`, `databasechangelog`, `databasechangeloglock` |
| Marketplace & Order | `ph_marketplace_order_db` | `dev` | `partner_projections`, `products`, `orders`, `order_items`, `outbox_events`, `processed_events`, `idempotency_keys`, `databasechangelog`, `databasechangeloglock` |
| Report & Settlement | `ph_report_settlement_db` | `dev` | `partner_projections`, `settlement_batches`, `settlement_ledger_entries`, `order_analytics_snapshots`, `outbox_events`, `processed_events`, `idempotency_keys`, `databasechangelog`, `databasechangeloglock` |

**Rules:**
- Zero cross-service SQL joins or shared tables.
- All monetary columns use `NUMERIC(19, 2)` with `BigDecimal` scale 2 (`RoundingMode.HALF_EVEN`).
- Financial equations enforced by PostgreSQL `CHECK` constraints inside `orders`, `order_items`, and `settlement_batches`.

---

## 2. End-to-End Cross-Service Data Flow

```mermaid
sequenceDiagram
    autonumber
    participant Client
    participant GW as API Gateway :8080
    participant ID as Identity :8081
    participant MP as Marketplace :8082
    participant RS as Settlement :8083
    participant MQ as RabbitMQ

    Client->>GW: POST /api/v1/partners (Idempotency-Key)
    GW->>ID: Forward + verified JWT headers
    ID->>ID: Write dev.partners + dev.idempotency_keys + dev.audit_logs

    Client->>ID: POST /api/v1/partners/{id}/approve (ADMIN)
    ID->>ID: Tx: update dev.partners(ACTIVE) + insert dev.outbox_events(partner.approved.v1)
    ID-->>MQ: OutboxRelay (SKIP LOCKED + confirm) publishes partner.approved.v1
    MQ-->>MP: Consumer checks dev.processed_events -> upsert dev.partner_projections
    MQ-->>RS: Consumer checks dev.processed_events -> upsert dev.partner_projections

    Client->>MP: POST /api/v1/orders (Idempotency-Key, CUSTOMER)
    MP->>MP: Tx: atomic stock decrement + insert dev.orders + dev.order_items + dev.outbox_events(order.placed.v1)
    Client->>MP: POST /api/v1/orders/{id}/confirm -> /fulfill
    MP->>MP: Tx: lock dev.orders(FOR UPDATE) -> FULFILLED + dev.outbox_events(order.fulfilled.v1)
    MP-->>MQ: OutboxRelay publishes order.fulfilled.v1
    MQ-->>RS: Consumer checks dev.processed_events -> upsert dev.order_analytics_snapshots + insert dev.settlement_ledger_entries(FULFILLMENT)

    Client->>RS: POST /api/v1/settlements/batches (FINANCE_OPS maker)
    RS->>RS: Tx: lock PENDING ledger rows -> insert dev.settlement_batches(GENERATED) + link batch_id
    Client->>RS: POST /api/v1/settlements/batches/{id}/approve (FINANCE_OPS checker != maker)
    RS->>RS: Tx: update batch -> APPROVED + outbox event
    Client->>RS: POST /api/v1/settlements/batches/{id}/mark-paid
    RS->>RS: Tx: update batch -> PAID + mark ledger rows SETTLED + outbox event
```

---

## 3. Entity Relationships Per Database

### A. `ph_identity_partner_db.dev`
```mermaid
erDiagram
    PARTNERS ||--o{ USERS : "employs (nullable partner_id)"
    USERS ||--o{ REFRESH_TOKENS : "owns (family_id rotation)"
    PARTNERS {
        uuid id PK
        varchar business_code UK
        varchar license_number UK
        int commission_bps "0..5000"
        varchar currency "3-char ISO"
        varchar payout_account_ref "tokenized only"
        varchar status "PENDING_REVIEW|ACTIVE|SUSPENDED"
        bigint version
    }
    USERS {
        uuid id PK
        varchar email UK
        varchar password_hash "BCrypt"
        varchar role "ADMIN|FINANCE_OPS|PARTNER|CUSTOMER"
        uuid partner_id FK
        varchar status "ACTIVE|DISABLED|LOCKED"
        bigint version
    }
    REFRESH_TOKENS {
        uuid id PK
        uuid user_id FK
        uuid family_id
        varchar token_hash UK "SHA-256"
        timestamptz expires_at
        timestamptz revoked_at
    }
```

### B. `ph_marketplace_order_db.dev`
```mermaid
erDiagram
    PARTNER_PROJECTIONS ||--o{ PRODUCTS : lists
    PARTNER_PROJECTIONS ||--o{ ORDERS : fulfills
    ORDERS ||--|{ ORDER_ITEMS : contains
    PRODUCTS ||--o{ ORDER_ITEMS : ordered_in
    ORDERS {
        uuid id PK
        varchar order_number UK
        uuid customer_id
        uuid partner_id FK
        varchar status "PLACED|CONFIRMED|FULFILLED|CANCELLED"
        numeric subtotal_amount
        numeric discount_amount
        numeric tax_amount
        numeric grand_total_amount "sub - disc + tax"
        numeric commission_amount
        numeric net_partner_amount "sub - disc - comm"
        bigint version
    }
    PRODUCTS {
        uuid id PK
        uuid partner_id FK
        varchar sku
        numeric unit_price "> 0"
        int tax_rate_bps "0..3000"
        int stock_qty ">= 0"
        bigint version
    }
```

### C. `ph_report_settlement_db.dev`
```mermaid
erDiagram
    SETTLEMENT_BATCHES ||--o{ SETTLEMENT_LEDGER_ENTRIES : aggregates
    SETTLEMENT_BATCHES {
        uuid id PK
        varchar batch_number UK
        uuid partner_id
        date period_start
        date period_end
        numeric gross_amount
        numeric reversal_amount
        numeric commission_amount
        numeric net_payout_amount "gross - rev - comm"
        varchar status "GENERATED|APPROVED|PAID"
        uuid created_by
        uuid approved_by "!= created_by"
    }
    SETTLEMENT_LEDGER_ENTRIES {
        uuid id PK
        uuid order_id "UK with entry_type"
        uuid partner_id
        uuid batch_id FK
        varchar entry_type "FULFILLMENT|REVERSAL"
        numeric gross_amount
        numeric commission_amount
        numeric net_amount
        uuid event_id UK
        varchar status "PENDING|BATCHED|SETTLED"
    }
```

---

## 4. Transactional Reliability Mechanisms
- **Outbox (`outbox_events`):** Written inside the same DB transaction as the state change. Relayed by `OutboxRelayScheduler` using `FOR UPDATE SKIP LOCKED` + correlated RabbitMQ publisher confirms + exponential backoff + `DEAD` state after `OUTBOX_MAX_ATTEMPTS`.
- **Inbox (`processed_events`):** Composite PK `(event_id, consumer_name)` guarantees at-most-once projection/ledger side effects on duplicate deliveries.
- **Out-of-order protection:** Projection updates ignore events with `occurredAt < last_event_at`; settlement consumer records offsetting `REVERSAL` automatically if `CANCELLED` arrived before `FULFILLMENT`.
- **Idempotency (`idempotency_keys`):** Composite PK `(idempotency_key, scope, actor_id)` with SHA-256 request hash check (`409` on payload mismatch) and hourly scheduled cleanup.
