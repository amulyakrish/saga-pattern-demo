# Saga Pattern Implementation - Architecture Details

## Overview

This project implements the **Orchestration-based Saga Pattern** to handle distributed transactions in a payment processing system. The key challenge it solves is the **timeout scenario** where a payment provider (like PayPal) successfully processes a payment, but the client times out before receiving the response.

## Core Problem

```
Client Request → PayPal API
                    ↓
                Processing (4-6 seconds)
                    ↓
    Timeout! ←      ✓ Payment Success
    (3 seconds)

Client thinks: FAILED ❌
PayPal says: SUCCESS ✅

❓ How do we reconcile this?
```

## Solution: Saga Pattern with Reconciliation

### Components

#### 1. **Domain Layer**

**Entities:**

- `PaymentTransaction`: Core payment data
  - States: PENDING, PROCESSING, PENDING_VERIFICATION, SUCCESS, FAILED, COMPENSATING, COMPENSATED
- `SagaState`: Tracks saga execution
  - States: STARTED, PAYMENT_INITIATED, PAYMENT_COMPLETED, PAYMENT_TIMEOUT, PENDING_RECONCILIATION, RECONCILED, COMPENSATING, COMPENSATED, COMPLETED, FAILED

- `PaymentEvent`: Audit trail
  - Every state change is recorded

> **Note:** You might wonder why we need both `SagaState` (current state) and `PaymentEvent` (history) when events already track the workflow. See [detailed explanation here](#-why-both-saga_states-and-payment_events) - TL;DR: saga_states enables O(1) queries for current state, while payment_events provides immutable audit trail.

#### 2. **Strategy Layer**

**Payment Strategies:**

- `PaymentStrategy`: Interface
- `PayPalPaymentStrategy`: Simulates slow API with timeout
- `CreditCardPaymentStrategy`: Faster, reliable payment

Each strategy implements:

- `executePayment()`: Process payment
- `verifyPaymentStatus()`: Check with provider (for reconciliation)
- `compensatePayment()`: Issue refund

#### 3. **Saga Orchestration Layer**

**SagaOrchestrator:**

- Central coordinator for payment workflow
- Manages state transitions
- Handles timeout scenarios
- Triggers reconciliation

**Workflow:**

```
1. Initialize Saga (STARTED)
2. Execute Payment (PAYMENT_INITIATED)
3. Wait for response
   ├─ Success → Mark SUCCESS → COMPLETED
   ├─ Timeout → Mark PENDING_VERIFICATION → PENDING_RECONCILIATION
   └─ Failure → Mark FAILED → FAILED
```

#### 4. **Reconciliation Layer**

**PaymentReconciliationService:**

- **Scheduled Job**: Runs every 10 seconds
- Finds transactions with `PENDING_VERIFICATION` status
- Queries payment provider for actual status
- Updates local database to match provider

**Algorithm:**

```
Every 10 seconds:
1. Find all PENDING_VERIFICATION transactions
2. For each transaction:
   a. Call provider's verify API
   b. If SUCCESS at provider:
      - Update local status to SUCCESS
      - Complete saga
   c. If FAILED/NOT_FOUND:
      - Update local status to FAILED
   d. If still PENDING:
      - Keep checking in next cycle
3. Max retry attempts: 3
```

#### 5. **Compensation Layer**

**CompensationService:**

- Handles rollback scenarios
- Issues refunds when needed
- Can be triggered manually or automatically

## Sequence Diagrams

### Normal Success Flow

```
Client → Controller → PaymentService → SagaOrchestrator → PayPalStrategy → PayPal API
                                                                ↓
                                                            ✓ SUCCESS (fast)
                                                                ↓
Status: SUCCESS ←←←←←←←←←←←←←←←←←←←←←←←←←←←←←←←←←←←←←←←←←←←←←←←←┘
```

### Timeout Flow (The Key Scenario)

```
Client → Controller → PaymentService → SagaOrchestrator → PayPalStrategy → PayPal API
                                            ↓                                   ↓
                                      TIMEOUT (3s)                      ✓ SUCCESS (5s)
                                            ↓                                   ↓
Status: PENDING_VERIFICATION ←←←←←←←←←←←←←←┘                    [PayPal DB: SUCCESS]

... 10 seconds later ...

ReconciliationService (Scheduled)
    ↓
Query PayPalStrategy.verifyPaymentStatus()
    ↓
PayPal API: "Yes, transaction XYZ is SUCCESS"
    ↓
Update local DB: PENDING_VERIFICATION → SUCCESS
    ↓
Complete Saga: PENDING_RECONCILIATION → COMPLETED
```

### Compensation Flow

```
Admin → Compensate API → CompensationService → PayPalStrategy → PayPal Refund API
                                ↓
                    Status: COMPENSATING
                                ↓
                        Refund processed
                                ↓
                    Status: COMPENSATED
```

## State Machine

### PaymentTransaction States

```
PENDING → PROCESSING → SUCCESS
    ↓           ↓
    ↓      PENDING_VERIFICATION → SUCCESS (after reconciliation)
    ↓           ↓
    ↓       FAILED
    ↓
FAILED

SUCCESS → COMPENSATING → COMPENSATED
```

### SagaState States

```
STARTED → PAYMENT_INITIATED → PAYMENT_COMPLETED → COMPLETED

STARTED → PAYMENT_INITIATED → PAYMENT_TIMEOUT → PENDING_RECONCILIATION → RECONCILED → COMPLETED

STARTED → PAYMENT_INITIATED → FAILED

COMPLETED → COMPENSATING → COMPENSATED
```

## Key Design Patterns

### 1. **Strategy Pattern**

- Different payment methods (PayPal, CreditCard) implement same interface
- Easy to add new payment providers

### 2. **Orchestration-based Saga**

- Central coordinator (SagaOrchestrator) manages workflow
- Alternative: Choreography-based (event-driven, more complex)

### 3. **Event Sourcing (Partial)**

- All state changes logged in `PaymentEvent`
- Complete audit trail
- Can reconstruct transaction history

### 4. **Idempotency**

- Each transaction has unique ID
- Duplicate order IDs rejected
- Safe to retry operations

### 5. **Circuit Breaker (Implicit)**

- Max retry attempts prevents infinite loops
- Manual intervention required after max retries

## Configuration

### Timeouts

```yaml
payment:
  strategies:
    paypal:
      timeout-ms: 3000 # Client-side timeout
    # PayPal actual processing: 4-6 seconds (simulated)
```

### Reconciliation

```yaml
saga:
  reconciliation-interval-ms: 10000 # Check every 10 seconds
  max-retry-attempts: 3
```

## Database Schema

### payment_transactions

- `id` (UUID): Primary key
- `order_id` (String): Business key (unique)
- `amount`, `currency`: Payment amount
- `payment_method`: PAYPAL, CREDIT_CARD, etc.
- `status`: PaymentStatus enum
- `external_transaction_id`: Provider's transaction ID
- `retry_count`: Number of reconciliation attempts
- `last_reconciliation_attempt`: Timestamp

### saga_states

- `id` (UUID): Primary key
- `transaction_id` (String): Links to PaymentTransaction
- `status`: SagaStatus enum
- `current_step`: Human-readable description
- `compensation_required`: Boolean flag

### payment_events

- `id` (Long): Auto-increment
- `transaction_id`: Links to PaymentTransaction
- `event_type`: EventType enum
- `description`: Event details
- `occurred_at`: Timestamp

---

### ❓ Why Both saga_states AND payment_events?

**Question:** "If payment_events already tracks the workflow history, why do we need saga_states?"

**Valid point!** Both seem to track what happens, but they serve fundamentally different purposes:

#### **The Key Difference**

| Aspect | saga_states | payment_events |
|--------|-------------|----------------|
| **Pattern** | State Machine | Event Log |
| **Storage** | 1 row per transaction (UPDATED) | Multiple rows per transaction (APPEND-ONLY) |
| **Purpose** | Current orchestration state | Complete immutable history |
| **Mutability** | Mutable (status changes) | Immutable (events never change) |
| **Query Pattern** | "What's the current state?" | "What happened over time?" |
| **Performance** | O(1) - Single row lookup | O(n) - Scan multiple events |

---

#### **1. Performance & Queryability**

**With saga_states (Current Approach):**
```sql
-- Find all sagas needing compensation (instant!)
SELECT * FROM saga_states WHERE compensation_required = true;
-- Result: Single query, indexed, fast

-- Find all sagas currently in reconciliation
SELECT * FROM saga_states WHERE status = 'PENDING_RECONCILIATION';
-- Result: O(1) lookup per transaction
```

**Without saga_states (Events Only):**
```sql
-- Find all sagas needing compensation (SLOW!)
SELECT DISTINCT transaction_id FROM payment_events 
WHERE event_type = 'COMPENSATION_INITIATED'
  AND transaction_id NOT IN (
    SELECT transaction_id FROM payment_events 
    WHERE event_type = 'COMPENSATION_COMPLETED'
  );
-- Result: Multiple table scans, no indexes help, O(n²) complexity

-- Find current state of a saga (requires event scan)
SELECT transaction_id, event_type, occurred_at
FROM payment_events
WHERE transaction_id = 'abc-123'
ORDER BY occurred_at DESC
LIMIT 1;
-- Result: Requires full event scan per transaction
```

**Performance Impact:**
- Reconciliation runs every 10 seconds
- With 10,000 pending transactions
- saga_states: ~10ms query
- payment_events only: ~5,000ms query (500x slower!)

---

#### **2. Compensation Tracking**

**saga_states has specific compensation fields:**
```java
@Column
private Boolean compensationRequired = false;

@Column
private String compensationDetails;
```

**Why this matters:**
```sql
-- Find ALL sagas needing compensation (single query)
SELECT * FROM saga_states WHERE compensation_required = true;

-- vs. reconstructing from events (complex query)
SELECT DISTINCT pe1.transaction_id 
FROM payment_events pe1
WHERE pe1.event_type = 'COMPENSATION_INITIATED'
  AND NOT EXISTS (
    SELECT 1 FROM payment_events pe2 
    WHERE pe2.transaction_id = pe1.transaction_id 
      AND pe2.event_type = 'COMPENSATION_COMPLETED'
      AND pe2.occurred_at > pe1.occurred_at
  );
```

---

#### **3. State Machine vs Event Sourcing**

**saga_states represents the STATE MACHINE:**
```
[STARTED] → [PAYMENT_INITIATED] → [PAYMENT_TIMEOUT] → [PENDING_RECONCILIATION] → [COMPLETED]
     ↓                                                          ↓
   Current position in workflow                         Where we are NOW
```

**payment_events represents EVENT SOURCING:**
```
Event 1: Payment initiated (10:00:00)
Event 2: Payment processing (10:00:01)
Event 3: Timeout occurred (10:00:03)
Event 4: Reconciliation started (10:00:10)
Event 5: Reconciliation completed (10:00:11)
     ↓
Timeline of what HAPPENED (immutable history)
```

**They answer different questions:**
- saga_states: **"Where is this saga RIGHT NOW?"** → For orchestration decisions
- payment_events: **"What happened to reach this state?"** → For audit/debugging

---

#### **4. Real-World Example: Compensation Service**

**Code from CompensationService.java:**
```java
public void compensateAllPending() {
    // Find sagas needing compensation
    var sagasRequiringCompensation = sagaStateRepository.findByCompensationRequiredTrue();
    
    for (SagaState saga : sagasRequiringCompensation) {
        if (saga.getStatus() != SagaStatus.COMPENSATED 
                && saga.getStatus() != SagaStatus.COMPENSATING) {
            compensatePayment(saga.getTransactionId(), saga.getCompensationDetails());
        }
    }
}
```

**Why saga_states is perfect here:**
1. **Efficient**: Single query with index on `compensation_required`
2. **State check**: `saga.getStatus()` gives current state instantly
3. **Metadata**: `saga.getCompensationDetails()` has context

**If using only payment_events:**
```java
// Would need to:
1. Query all compensation events
2. Group by transaction_id
3. For each transaction, scan all events to determine current state
4. Filter out already compensated ones
5. Reconstruct compensation details from event data

// Result: Complex, slow, error-prone
```

---

#### **5. Domain Separation**

| Concern | Responsible Entity |
|---------|-------------------|
| **Business Domain** | payment_transactions (money/customer) |
| **Workflow Domain** | saga_states (orchestration) |
| **History Domain** | payment_events (audit/compliance) |

This separation follows **Single Responsibility Principle**.

---

#### **6. When You WOULD Use Events Only (Event Sourcing)**

In a pure **Event Sourcing** architecture:
- ✅ No saga_states table
- ✅ Derive current state by replaying events
- ✅ Perfect for: Banking, Blockchain, whereevery change must be auditable
- ❌ More complex
- ❌ Performance overhead
- ❌ Not needed for most applications

**Our approach (CQRS-lite):**
- ✅ saga_states = Read Model (current state, optimized for queries)
- ✅ payment_events = Write Model (append-only log)
- ✅ Best of both worlds: Performance + Auditability

---

#### **Summary Table**

| Use Case | Best Table | Why |
|----------|-----------|-----|
| Find current saga status | saga_states | O(1) lookup |
| Find sagas needing compensation | saga_states | Indexed boolean field |
| Find all sagas in reconciliation | saga_states | Simple WHERE clause |
| Audit trail for compliance | payment_events | Immutable history |
| Debug "what happened?" | payment_events | Timeline of events |
| Reconstruct state at time T | payment_events | Replay events up to T |
| Check if saga finished | saga_states | Check status + completed_at |
| Count events per transaction | payment_events | Aggregate query |

---

#### **The Bottom Line**

```
saga_states    = "What's happening NOW?" (Command/Orchestration)
payment_events = "What happened THEN?" (Audit/History)
```

**Think of it like:**
- 🚗 **GPS Current Location** (saga_states): "You are here, go this way"
- 🗺️ **Trip History** (payment_events): "You drove through these 50 cities"

You need the GPS for navigation (orchestration), but you also want the trip history for your travel journal (audit)!

**Could you navigate using only trip history?** Yes, but it's painfully slow and complex. The GPS current location makes real-time decisions instant and simple.

---

## API Endpoints

| Method | Endpoint                        | Description           |
| ------ | ------------------------------- | --------------------- |
| POST   | `/api/payments`                 | Initiate payment      |
| GET    | `/api/payments/{id}`            | Get payment status    |
| GET    | `/api/payments`                 | List all payments     |
| POST   | `/api/payments/{id}/reconcile`  | Manual reconciliation |
| POST   | `/api/payments/{id}/compensate` | Initiate refund       |
| GET    | `/api/payments/health`          | Health check          |

## Error Handling

### Timeout Exception

- Caught by SagaOrchestrator
- Transaction marked as PENDING_VERIFICATION
- Reconciliation service will verify later

### Processing Exception

- Payment definitively failed
- Transaction marked as FAILED
- No reconciliation needed

### Reconciliation Failure

- Max retries reached
- Manual intervention required
- Alert/notification should be sent (future enhancement)

## Security Considerations (Future)

1. **Authentication/Authorization**: Add JWT or OAuth2
2. **PCI Compliance**: Don't store card numbers
3. **Encryption**: Encrypt sensitive data at rest
4. **Rate Limiting**: Prevent abuse
5. **Webhook Verification**: Verify provider callbacks

## Monitoring & Observability (Future)

1. **Metrics**:
   - Payment success rate
   - Timeout rate
   - Reconciliation success rate
   - Average processing time

2. **Alerts**:
   - High timeout rate
   - Failed reconciliations
   - Compensation requests

3. **Tracing**:
   - Distributed tracing (Sleuth/Zipkin)
   - Correlation IDs across services

## Scalability Considerations

### Current (Single Instance)

- Scheduled reconciliation runs on single instance
- Good for demo/small scale

### Production (Multiple Instances)

- Use distributed scheduler (ShedLock)
- Or use message queue (Kafka/RabbitMQ)
- Event-driven saga with events
- Separate reconciliation service

## Testing Strategy

### Unit Tests

- Test each component in isolation
- Mock external dependencies

### Integration Tests

- Test complete workflow
- Use TestContainers for database

### Scenario Tests

1. **Happy Path**: Payment succeeds immediately
2. **Timeout Scenario**: Payment times out but succeeds at provider
3. **Failure Scenario**: Payment fails at provider
4. **Compensation**: Successful refund
5. **Idempotency**: Duplicate order rejected

## Advantages of This Implementation

✅ **Solves the timeout problem**: Reconciliation ensures consistency
✅ **Audit trail**: Complete history of all transactions
✅ **Compensation support**: Can rollback/refund when needed
✅ **Extensible**: Easy to add new payment providers
✅ **Observable**: Detailed logging and events
✅ **Idempotent**: Safe to retry operations

## Limitations & Future Improvements

❌ **Single instance only**: Needs distributed coordination for multiple instances
❌ **Polling-based**: Reconciliation polls periodically (webhooks would be better)
❌ **Synchronous**: Payment blocks until completion (async with callbacks better)
❌ **In-memory provider simulation**: Real integration needed
❌ **No notification system**: Should alert on failures

## References

- [Saga Pattern - Microservices.io](https://microservices.io/patterns/data/saga.html)
- [Martin Fowler - Patterns of Distributed Systems](https://martinfowler.com/articles/patterns-of-distributed-systems/)
- [Chris Richardson - Microservices Patterns](https://www.manning.com/books/microservices-patterns)
