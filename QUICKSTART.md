# Quick Start Guide - Saga Pattern Payment Demo

## Prerequisites

- **Java 17** or higher
- **Maven 3.6+**
- Optional: Postman or cURL for API testing

## Setup & Run

### 1. Navigate to Project Directory

```powershell
cd "c:\Users\amuly\Videos\Saga Pattern demo"
```

### 2. Build the Project

```powershell
mvn clean install
```

### 3. Run the Application

```powershell
mvn spring-boot:run
```

The application will start on **http://localhost:8080**

### 4. Verify Application is Running

```powershell
curl http://localhost:8080/api/payments/health
```

Or open in browser: http://localhost:8080/api/payments/health

Expected response:

```json
{
  "status": "UP",
  "service": "Payment Service with Saga Pattern"
}
```

## Quick Test - Demonstrate the Timeout Problem & Solution

### Step 1: Create a PayPal Payment (Will Timeout)

**PowerShell:**

```powershell
$body = @{
    amount = 99.99
    currency = "USD"
    paymentMethod = "PAYPAL"
    customerEmail = "test@example.com"
    orderId = "ORDER-DEMO-001"
    description = "Testing timeout scenario"
} | ConvertTo-Json

$response = Invoke-RestMethod -Uri "http://localhost:8080/api/payments" `
    -Method Post `
    -ContentType "application/json" `
    -Body $body

Write-Host "Transaction ID: $($response.transactionId)"
Write-Host "Initial Status: $($response.status)"

# Store transaction ID for next step
$txnId = $response.transactionId
```

**cURL (alternative):**

```bash
curl -X POST http://localhost:8080/api/payments \
  -H "Content-Type: application/json" \
  -d '{
    "amount": 99.99,
    "currency": "USD",
    "paymentMethod": "PAYPAL",
    "customerEmail": "test@example.com",
    "orderId": "ORDER-DEMO-001",
    "description": "Testing timeout scenario"
  }'
```

**Expected Initial Response:**

```json
{
  "transactionId": "abc-123-xyz",
  "orderId": "ORDER-DEMO-001",
  "amount": 99.99,
  "currency": "USD",
  "status": "PENDING_VERIFICATION",
  "message": "Payment status unknown - verification in progress"
}
```

📝 **What happened?**

- PayPal took too long to respond (4-6 seconds)
- Client timed out after 3 seconds
- Status is `PENDING_VERIFICATION` - we don't know if payment succeeded!

### Step 2: Check Status Immediately

**PowerShell:**

```powershell
Invoke-RestMethod -Uri "http://localhost:8080/api/payments/$txnId"
```

**cURL:**

```bash
curl http://localhost:8080/api/payments/{transactionId}
```

**Response:** Still `PENDING_VERIFICATION`

### Step 3: Wait 10-15 Seconds

⏳ The reconciliation service runs every 10 seconds...

### Step 4: Check Status Again

**PowerShell:**

```powershell
$status = Invoke-RestMethod -Uri "http://localhost:8080/api/payments/$txnId"
Write-Host "Final Status: $($status.status)"
Write-Host "External ID: $($status.externalTransactionId)"
```

**Expected Response:**

```json
{
  "transactionId": "abc-123-xyz",
  "orderId": "ORDER-DEMO-001",
  "amount": 99.99,
  "currency": "USD",
  "status": "SUCCESS",
  "externalTransactionId": "PAYPAL-xxxx-yyyy-zzzz",
  "message": "Payment completed successfully"
}
```

✅ **Problem Solved!**

- Even though client timed out
- PayPal actually processed the payment successfully
- Reconciliation service verified with PayPal
- Database updated to `SUCCESS`

## View All Transactions

**PowerShell:**

```powershell
Invoke-RestMethod -Uri "http://localhost:8080/api/payments" | ConvertTo-Json -Depth 5
```

## Access H2 Database Console

1. Open browser: **http://localhost:8080/h2-console**
2. Use these credentials:
   - **JDBC URL**: `jdbc:h2:mem:paymentdb`
   - **Username**: `sa`
   - **Password**: _(leave blank)_
3. Click **Connect**

### Useful Queries:

**View all transactions:**

```sql
SELECT * FROM payment_transactions ORDER BY created_at DESC;
```

**View saga states:**

```sql
SELECT * FROM saga_states ORDER BY created_at DESC;
```

**View payment events (audit trail):**

```sql
SELECT
    transaction_id,
    event_type,
    description,
    occurred_at
FROM payment_events
ORDER BY occurred_at DESC;
```

**View pending verification transactions:**

```sql
SELECT
    id,
    order_id,
    amount,
    status,
    retry_count,
    last_reconciliation_attempt
FROM payment_transactions
WHERE status = 'PENDING_VERIFICATION';
```

## Test Different Scenarios

### Scenario 1: Fast Payment (Credit Card)

```powershell
$body = @{
    amount = 50.00
    currency = "USD"
    paymentMethod = "CREDIT_CARD"
    customerEmail = "cc@example.com"
    orderId = "ORDER-CC-001"
} | ConvertTo-Json

Invoke-RestMethod -Uri "http://localhost:8080/api/payments" `
    -Method Post `
    -ContentType "application/json" `
    -Body $body
```

Expected: Immediate `SUCCESS` (credit card is faster)

### Scenario 2: Manual Reconciliation

```powershell
Invoke-RestMethod -Uri "http://localhost:8080/api/payments/$txnId/reconcile" -Method Post
```

### Scenario 3: Compensation (Refund)

```powershell
Invoke-RestMethod -Uri "http://localhost:8080/api/payments/$txnId/compensate?reason=Customer%20requested%20refund" -Method Post
```

## Check Application Logs

Watch the console output to see:

- 🔵 Payment processing logs
- 🟡 Timeout warnings
- 🟢 Reconciliation success messages
- 🔴 Any errors

Look for logs like:

```
[INFO] PayPal: Processing payment for order: ORDER-DEMO-001
[WARN] PayPal: Timeout for order: ORDER-DEMO-001 - but PayPal may have processed it!
[INFO] Saga status updated: PAYMENT_TIMEOUT
...
[INFO] Starting reconciliation job...
[INFO] Found 1 transactions pending verification
[INFO] ✓ Payment verified as SUCCESS at provider
[INFO] ✓ Transaction successfully reconciled and marked as SUCCESS
```

## Understanding the Components

### 1. Payment Strategies

- **PayPal**: Slow (4-6 sec), causes timeouts
- **Credit Card**: Fast (0.5-1 sec), reliable

### 2. Saga Orchestrator

- Manages payment workflow
- Handles timeout scenarios
- Updates transaction states

### 3. Reconciliation Service

- **Scheduled job** (runs every 10 seconds)
- Checks `PENDING_VERIFICATION` transactions
- Verifies with payment provider
- Updates database

### 4. Compensation Service

- Handles refunds
- Rollback operations
- Manual or automatic

## Troubleshooting

### Application won't start

```powershell
# Check Java version
java -version  # Should be 17+

# Check Maven version
mvn -version

# Clean and rebuild
mvn clean install -U
```

### Port 8080 already in use

Edit `src/main/resources/application.yml`:

```yaml
server:
  port: 8081 # Change to different port
```

### Database errors

The application uses H2 in-memory database. It's created fresh on each startup. No setup needed.

## Next Steps

1. **Read the Architecture**: See [ARCHITECTURE.md](ARCHITECTURE.md)
2. **Explore API Examples**: See [API_EXAMPLES.md](API_EXAMPLES.md)
3. **Check Code**: Browse the Java source code
4. **Customize**: Modify timeouts, add new payment strategies

## Key Files to Explore

- **Domain Entities**: `src/main/java/com/payment/domain/entity/`
- **Payment Strategies**: `src/main/java/com/payment/strategy/impl/`
- **Saga Orchestrator**: `src/main/java/com/payment/saga/SagaOrchestrator.java`
- **Reconciliation**: `src/main/java/com/payment/service/PaymentReconciliationService.java`
- **API Controller**: `src/main/java/com/payment/controller/PaymentController.java`

## Summary

This demo shows how the **Saga Pattern** solves the distributed transaction problem where:

- ❌ **Problem**: Payment provider succeeds but client times out
- ✅ **Solution**: Reconciliation service verifies actual status and updates database

The pattern ensures **eventual consistency** between your system and external payment providers.

---

**Happy Testing! 🚀**

For questions or issues, check the logs and database state using H2 console.
