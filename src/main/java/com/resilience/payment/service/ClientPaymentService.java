package com.resilience.payment.service;

import com.resilience.payment.breaker.CircuitBreaker;
import com.resilience.payment.model.PaymentRequest;
import com.resilience.payment.model.PaymentResponse;
import com.resilience.payment.model.TransactionStatus;
import com.resilience.payment.processor.PaymentProcessor;
import com.resilience.payment.metrics.MetricsCollector;

import java.util.Random;
import java.util.concurrent.*;

/**
 * Handles the resilient execution of payments, including circuit breaking, retries,
 * exponential backoff with jitter, SLA enforcement, and compensating rollbacks.
 */
public class ClientPaymentService {
    private final PaymentProcessor processor;
    private final CircuitBreaker circuitBreaker;
    private final MetricsCollector metrics;
    private final ExecutorService asyncExecutor;
    private final Random random = new Random();

    private final long slaTimeoutMs = 3000;
    private final long attemptTimeoutMs = 1000;
    private final int maxRetries = 4;
    private final long baseBackoffMs;

    public ClientPaymentService(PaymentProcessor processor, CircuitBreaker circuitBreaker, 
                                 MetricsCollector metrics, ExecutorService asyncExecutor, long baseBackoffMs) {
        this.processor = processor;
        this.circuitBreaker = circuitBreaker;
        this.metrics = metrics;
        this.asyncExecutor = asyncExecutor;
        this.baseBackoffMs = baseBackoffMs;
    }

    public ClientPaymentService(PaymentProcessor processor, CircuitBreaker circuitBreaker, 
                                 MetricsCollector metrics, ExecutorService asyncExecutor) {
        this(processor, circuitBreaker, metrics, asyncExecutor, 100); // 100ms base default
    }

    /**
     * Executes a payment transaction with fault tolerance.
     */
    public PaymentResponse executePayment(PaymentRequest request) {
        metrics.incrementTotalTransactions();

        // 1. Check Circuit Breaker at the transaction level
        if (!circuitBreaker.allowRequest()) {
            metrics.incrementCircuitBreakerTrips();
            System.out.printf("[Client] Transaction %s short-circuited by Circuit Breaker (State: %s).%n", 
                    request.getTransactionId(), circuitBreaker.getState());
            metrics.incrementFailedTransactions();
            return new PaymentResponse(request.getTransactionId(), TransactionStatus.FAILED, 
                    "Circuit Breaker OPEN", request.getAmount());
        }

        long startTime = System.currentTimeMillis();
        int attempt = 0;
        boolean transactionSucceeded = false;
        PaymentResponse successResponse = null;
        String lastFailureReason = "Unknown";

        while (attempt <= maxRetries) {
            long elapsed = System.currentTimeMillis() - startTime;
            long remainingTime = slaTimeoutMs - elapsed;

            if (remainingTime <= 0) {
                lastFailureReason = "SLA Timeout Exceeded before attempt " + attempt;
                break;
            }

            if (attempt > 0) {
                request.setRetry(true);
                metrics.incrementTotalRetries();
                System.out.printf("[Client] Retrying transaction %s (attempt %d, elapsed %d ms, remaining SLA %d ms)...%n", 
                        request.getTransactionId(), attempt, elapsed, remainingTime);
            }

            long callTimeout = Math.min(remainingTime, attemptTimeoutMs);
            Future<PaymentResponse> future = null;
            try {
                // Execute downstream call asynchronously with a timeout
                future = asyncExecutor.submit(() -> processor.process(request));
                PaymentResponse response = future.get(callTimeout, TimeUnit.MILLISECONDS);
                
                if (response != null && response.getStatus() == TransactionStatus.SUCCESS) {
                    transactionSucceeded = true;
                    successResponse = response;
                    break; // Success! Exit retry loop
                } else {
                    lastFailureReason = response != null ? response.getMessage() : "Null response";
                }

            } catch (TimeoutException e) {
                if (future != null) {
                    future.cancel(true); // Interrupt background thread running the request
                }
                lastFailureReason = "Timeout after " + callTimeout + " ms";
                if (callTimeout >= remainingTime) {
                    System.out.printf("[Client] SLA Timeout: Attempt %d for %s took longer than remaining %d ms.%n", 
                            attempt, request.getTransactionId(), remainingTime);
                    break; // Stop retries, SLA is breached
                } else {
                    System.out.printf("[Client] Per-Attempt Timeout: Attempt %d for %s timed out at %d ms. Retrying...%n", 
                            attempt, request.getTransactionId(), attemptTimeoutMs);
                }

            } catch (ExecutionException e) {
                Throwable cause = e.getCause();
                lastFailureReason = cause != null ? cause.getMessage() : e.getMessage();
                System.out.printf("[Client] Attempt %d for %s failed due to: %s.%n", 
                        attempt, request.getTransactionId(), lastFailureReason);

            } catch (InterruptedException e) {
                if (future != null) {
                    future.cancel(true); // Interrupt background thread
                }
                Thread.currentThread().interrupt();
                lastFailureReason = "Interrupted";
                break;
            }

            // Prepare for next attempt
            attempt++;
            if (attempt <= maxRetries) {
                long currentElapsed = System.currentTimeMillis() - startTime;
                long timeLeft = slaTimeoutMs - currentElapsed;
                if (timeLeft <= 5) {
                    // SLA has practically expired, no time left
                    break;
                }

                // Exponential backoff with full jitter: delay = base * 2^(attempt - 1) + jitter
                long targetDelay = baseBackoffMs * (1L << (attempt - 1));
                // Jitter: random between 0 and targetDelay
                long jitterDelay = random.nextInt((int) Math.max(1, targetDelay));
                long sleepTime = Math.min(jitterDelay, timeLeft);

                if (sleepTime > 0) {
                    System.out.printf("[Client] Backoff sleep for %d ms before attempt %d for transaction %s.%n", 
                            sleepTime, attempt, request.getTransactionId());
                    try {
                        Thread.sleep(sleepTime);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        lastFailureReason = "Interrupted during backoff";
                        break;
                    }
                }
            }
        }

        // 2. Record success or failure on the Circuit Breaker based on the final transaction outcome
        if (transactionSucceeded) {
            circuitBreaker.recordSuccess();
            metrics.incrementSuccessfulTransactions();
            return successResponse;
        } else {
            circuitBreaker.recordFailure();
            metrics.incrementRollbacks();
            System.out.printf("[Client] Initiating compensating rollback (reversal) for transaction %s. Reason: %s.%n", 
                    request.getTransactionId(), lastFailureReason);
            try {
                // Execute reversal with a fixed timeout of 1 second
                Future<PaymentResponse> reversalFuture = asyncExecutor.submit(() -> 
                    processor.reverse(request.getTransactionId(), request.getAmount())
                );
                PaymentResponse revResponse = reversalFuture.get(1000, TimeUnit.MILLISECONDS);
                metrics.incrementReversedTransactions();
                return revResponse;
            } catch (Exception e) {
                System.out.printf("[Client] Reversal failed for transaction %s: %s.%n", 
                        request.getTransactionId(), e.getMessage());
                metrics.incrementFailedTransactions();
                return new PaymentResponse(request.getTransactionId(), TransactionStatus.FAILED, 
                        "Failed and reversal failed: " + e.getMessage(), request.getAmount());
            }
        }
    }
}
