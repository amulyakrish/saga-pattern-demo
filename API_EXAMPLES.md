# Saga Pattern Payment Demo - API Examples

## 1. Initiate PayPal Payment (Normal Success)

```bash
curl -X POST http://localhost:8080/api/payments \
  -H "Content-Type: application/json" \
  -d '{
    "amount": 50.00,
    "currency": "USD",
    "paymentMethod": "PAYPAL",
    "customerEmail": "customer@example.com",
    "orderId": "ORDER-12345",
    "description": "Test payment"
  }'
```

## 2. Initiate PayPal Payment (Will Timeout - Demonstrates the Problem)

```bash
curl -X POST http://localhost:8080/api/payments \
  -H "Content-Type: application/json" \
  -d '{
    "amount": 100.00,
    "currency": "USD",
    "paymentMethod": "PAYPAL",
    "customerEmail": "timeout-test@example.com",
    "orderId": "ORDER-TIMEOUT-001",
    "description": "This will timeout but succeed at PayPal"
  }'
```

**Expected behavior:**

- Initial response shows `PENDING_VERIFICATION` status
- Reconciliation service will run within 10 seconds
- Status will be updated to `SUCCESS` after reconciliation

## 3. Initiate Credit Card Payment (Faster, Reliable)

```bash
curl -X POST http://localhost:8080/api/payments \
  -H "Content-Type: application/json" \
  -d '{
    "amount": 75.50,
    "currency": "USD",
    "paymentMethod": "CREDIT_CARD",
    "customerEmail": "cc-customer@example.com",
    "orderId": "ORDER-CC-001",
    "description": "Credit card payment"
  }'
```

## 4. Get Payment Status

```bash
curl http://localhost:8080/api/payments/{transactionId}
```

Replace `{transactionId}` with actual transaction ID from previous responses.

## 5. Get All Payments

```bash
curl http://localhost:8080/api/payments
```

## 6. Get Payments by Status

```bash
# Get pending verification payments
curl http://localhost:8080/api/payments?status=PENDING_VERIFICATION

# Get successful payments
curl http://localhost:8080/api/payments?status=SUCCESS

# Get failed payments
curl http://localhost:8080/api/payments?status=FAILED
```

## 7. Manual Reconciliation (Force Check with Provider)

```bash
curl -X POST http://localhost:8080/api/payments/{transactionId}/reconcile
```

## 8. Compensate Payment (Initiate Refund)

```bash
curl -X POST "http://localhost:8080/api/payments/{transactionId}/compensate?reason=Customer%20requested%20refund"
```

## 9. Health Check

```bash
curl http://localhost:8080/api/health
```

## Testing the Timeout Scenario (Step by Step)

### Step 1: Initiate a PayPal payment

```bash
curl -X POST http://localhost:8080/api/payments \
  -H "Content-Type: application/json" \
  -d '{
    "amount": 99.99,
    "currency": "USD",
    "paymentMethod": "PAYPAL",
    "customerEmail": "test@example.com",
    "orderId": "ORDER-TEST-TIMEOUT",
    "description": "Testing timeout scenario"
  }'
```

**Response:**

```json
{
  "transactionId": "abc-123",
  "orderId": "ORDER-TEST-TIMEOUT",
  "amount": 99.99,
  "currency": "USD",
  "status": "PENDING_VERIFICATION",
  "message": "Payment status unknown - verification in progress"
}
```

### Step 2: Check status immediately

```bash
curl http://localhost:8080/api/payments/abc-123
```

**Response:**

```json
{
  "status": "PENDING_VERIFICATION",
  "message": "Payment status unknown - verification in progress"
}
```

### Step 3: Wait 10-15 seconds for reconciliation service to run

### Step 4: Check status again

```bash
curl http://localhost:8080/api/payments/abc-123
```

**Response:**

```json
{
  "status": "SUCCESS",
  "externalTransactionId": "PAYPAL-xxx-yyy-zzz",
  "message": "Payment completed successfully"
}
```

✅ **The timeout problem is solved!**
Even though the client timed out, the reconciliation service verified with PayPal and updated the status to SUCCESS.

## PowerShell Examples (For Windows)

### Initiate Payment

```powershell
$body = @{
    amount = 50.00
    currency = "USD"
    paymentMethod = "PAYPAL"
    customerEmail = "test@example.com"
    orderId = "ORDER-PS-001"
    description = "Test from PowerShell"
} | ConvertTo-Json

Invoke-RestMethod -Uri "http://localhost:8080/api/payments" `
    -Method Post `
    -ContentType "application/json" `
    -Body $body
```

### Get Payment Status

```powershell
Invoke-RestMethod -Uri "http://localhost:8080/api/payments/{transactionId}"
```

### Get All Payments

```powershell
Invoke-RestMethod -Uri "http://localhost:8080/api/payments" | ConvertTo-Json -Depth 10
```

## Expected Log Output

When running the timeout scenario, you should see logs like:

```
[INFO] PayPal: Processing payment for order: ORDER-TEST-TIMEOUT
[WARN] PayPal: Timeout for order: ORDER-TEST-TIMEOUT - but PayPal may have processed it!
[INFO] Saga status updated: PAYMENT_TIMEOUT - Payment request timed out
[INFO] Transaction marked as PENDING_VERIFICATION

... (10 seconds later) ...

[INFO] Starting reconciliation job...
[INFO] Found 1 transactions pending verification
[INFO] Reconciling transaction: abc-123 (Order: ORDER-TEST-TIMEOUT)
[INFO] Provider verification result for transaction abc-123: Status = SUCCESS
[INFO] ✓ Payment verified as SUCCESS at provider for transaction: abc-123
[INFO] ✓ Transaction abc-123 successfully reconciled and marked as SUCCESS
```

## Database Console

Access H2 Console: http://localhost:8080/h2-console

**Connection Details:**

- JDBC URL: `jdbc:h2:mem:paymentdb`
- Username: `sa`
- Password: (leave blank)

**Useful Queries:**

```sql
-- View all transactions
SELECT * FROM payment_transactions ORDER BY created_at DESC;

-- View saga states
SELECT * FROM saga_states ORDER BY created_at DESC;

-- View payment events (audit trail)
SELECT * FROM payment_events ORDER BY occurred_at DESC;

-- View pending verification transactions
SELECT * FROM payment_transactions WHERE status = 'PENDING_VERIFICATION';

-- View successful transactions
SELECT * FROM payment_transactions WHERE status = 'SUCCESS';
```
