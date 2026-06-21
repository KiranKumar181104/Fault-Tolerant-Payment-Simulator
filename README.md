# Fault-Tolerant Payment Simulation Engine

This project is a systems simulation engine written in Java that models and tests distributed-systems resilience patterns under simulated network failure conditions. It demonstrates concurrent payment processing, idempotency, retries with exponential backoff and jitter, SLA timeouts, compensating rollbacks, and circuit breaking.

No real money, cards, or external APIs are involved; all components are simulated in-memory using standard Java SE library concurrency utilities.

---

## Architecture Overview

The system consists of the following components:

```mermaid
graph TD
    ClientSim[Client Simulator / Main] -->|Submit 50 transactions| ClientService[Client Payment Service]
    ClientService -->|Check CB| CB[Circuit Breaker]
    ClientService -->|Invoke with Retries / SLA| Processor[Payment Processor]
    Processor -->|Idempotent Guard| IdempStore[Idempotency Store]
    Processor -->|Inject Errors| FailureInjector[Failure Injector]
    ClientService -->|On Failure / Timeout | Rollback[Compensating Reversal]
    Rollback --> Processor
```

1. **Client Simulator (`Main.java`)**: Spawns concurrent transactions utilizing `ExecutorService` and simulates duplicate requests.
2. **Client Payment Service (`ClientPaymentService.java`)**: The client-side integration layer that wraps requests with a Circuit Breaker, manages the retry loop with exponential backoff and jitter, enforces the 3-second SLA, and triggers rollbacks (compensating reversals) on failures or timeouts.
3. **Circuit Breaker (`CircuitBreaker.java`)**: A thread-safe state machine (`CLOSED`, `OPEN`, `HALF_OPEN`) using a sliding window of request outcomes. It short-circuits calls during outages to protect resources.
4. **Payment Processor (`PaymentProcessor.java`)**: Represents the downstream acquirer ledger. It tracks transaction states and supports pre-emptive reversals.
5. **Idempotency Store (`IdempotencyStore.java`)**: Intercepts duplicate submissions using unique tokens. It blocks concurrent duplicate requests until the active execution completes, preventing double-processing.
6. **Failure Injector (`FailureInjector.java`)**: Injects simulated errors based on command-line configurations and probabilities.

---

## Distributed Resilience Design Decisions

### 1. Exponential Backoff with Full Jitter
* **Why?** If multiple concurrent threads fail due to a downstream bottleneck, retrying at fixed intervals (e.g. exactly 1 second) causes them to hit the system in synchronized waves ("thundering herd" or "retry storm"). By doubling the base interval (exponential backoff) and applying a random variance (full jitter), the retries are distributed evenly over time, allowing the downstream system to recover.

### 2. Circuit Breaker Pattern
* **Why?** If the downstream processor goes offline or suffers a severe degradation, continuing to send requests will lock up client threads (waiting for timeouts) and crash the client service due to thread exhaustion. The circuit breaker trips to `OPEN` when the failure rate exceeds 50%, immediately rejecting subsequent requests (fail-fast) during a cooldown period to protect both systems.

### 3. Idempotency Lock (`IN_PROGRESS` and `COMPLETED` States)
* **Why?** If a client times out waiting for a response, it cannot know if the request succeeded downstream but the network dropped the response, or if the request never reached downstream. If the client retries, a naive database insert will result in a double charge. 
* Our `IdempotencyStore` maintains states:
  - If a key is `COMPLETED`, it returns the cached response.
  - If a key is `IN_PROGRESS`, the duplicate thread blocks and waits on a monitor lock. Once the original thread completes, it notifies the duplicate thread and returns the same cached outcome. This guarantees single execution even under concurrent duplicate submissions.

### 4. Compensating Transactions (Rollbacks / Reversals)
* **Why?** In a distributed architecture, we cannot use database-level 2-Phase Commit (2PC) due to performance and network partitioning limits. Instead, we use the Saga pattern: if the client-side transaction SLA (3 seconds) is breached, the client triggers a compensating "reversal" request to cancel or refund any partial transaction state downstream.

### 5. Pre-emptive Reversals
* **Why?** Due to network out-of-order delivery, a client's rollback request might reach the processor *before* the original payment request does (e.g. if the original payment request was delayed in a network queue). If we process the payment request when it arrives later, it would charge the customer after a rollback was already registered.
* To prevent this, when a reversal arrives for a transaction that does not exist in the ledger, our processor registers a **pre-emptive reversal**. If the original request arrives later, the processor checks the ledger, detects the pre-emptive reversal, and automatically rejects the request.

---

## Failure Injection Modes

The engine can simulate 5 failure modes:
1. `TIMEOUT`: Downstream call exceeds the 3s SLA (simulated by a 5-second sleep).
2. `PARTIAL_SEND`: Truncated request data (simulated by throwing a malformed request exception immediately).
3. `API_DROP`: Connection dies mid-request (simulated by sleeping for a short random time and then throwing a socket exception).
4. `RETRY_STORM`: Overload caused by retries. The processor penalizes retry requests with an extra 1-second delay and an 80% failure rate, which trips the client-side circuit breaker.
5. `DUPLICATE_REQUEST`: Spawns duplicate requests concurrently with the same idempotency token.

---

## How to Run

### Requirements
- Java Development Kit (JDK 11 or later)
- Bash shell (WSL, Git Bash on Windows, or Linux/macOS)

### Compile
```bash
if [ ! -d bin ]; then mkdir bin; fi
javac -d bin -sourcepath src/main/java src/main/java/com/resilience/payment/Main.java
```

### Run Manually
You can run the engine directly using options:
```bash
java -cp bin com.resilience.payment.Main [options]
```

**Options**:
- `--concurrency <int>`: Number of concurrent client simulator threads (default: `50`).
- `--transactions <int>`: Total base transactions to run (default: `50`).
- `--failure-rate <double>`: Failure probability between `0.0` and `1.0` (default: `0.20`).
- `--failure-mode <modes>`: Comma-separated list of failure modes: `timeout`, `partial_send`, `api_drop`, `retry_storm`, `duplicate_request`, `all`, `none` (default: `none`).
- `--base-backoff <long>`: Client exponential backoff base delay in ms (default: `100`).

Example:
```bash
java -cp bin com.resilience.payment.Main --concurrency 50 --transactions 50 --failure-mode timeout,api_drop --failure-rate 0.20
```

### Run Automated Test Suite
To run the automated test suite verifying all failure configurations:
```bash
bash scripts/test_harness.sh
```
On Windows, you can execute it from Git Bash or direct the path to `bash.exe` (e.g. `& "C:\Program Files\Git\bin\bash.exe" scripts/test_harness.sh`).
All logs are captured in the `./logs/` directory.
