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
