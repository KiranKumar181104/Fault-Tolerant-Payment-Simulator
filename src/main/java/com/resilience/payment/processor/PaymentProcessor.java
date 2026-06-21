package com.resilience.payment.processor;

import com.resilience.payment.failure.FailureInjector;
import com.resilience.payment.model.PaymentRequest;
import com.resilience.payment.model.PaymentResponse;
import com.resilience.payment.model.TransactionStatus;
import com.resilience.payment.store.IdempotencyStore;

import java.util.concurrent.ConcurrentHashMap;

/**
 * Simulates a downstream payment gateway/processor.
 */
public class PaymentProcessor {
    private final IdempotencyStore idempotencyStore;
    private final FailureInjector failureInjector;
    
    // In-memory processor ledger: mapping transactionId -> TransactionStatus
    private final ConcurrentHashMap<String, TransactionStatus> txDb = new ConcurrentHashMap<>();

    public PaymentProcessor(IdempotencyStore idempotencyStore, FailureInjector failureInjector) {
        this.idempotencyStore = idempotencyStore;
        this.failureInjector = failureInjector;
    }

    /**
     * Processes a payment request wrapped in idempotency logic and error injection.
     */
    public PaymentResponse process(PaymentRequest request) throws Exception {
        return idempotencyStore.execute(request.getIdempotencyKey(), () -> {
            String txId = request.getTransactionId();
            
            // Check for pre-emptive reversals (e.g. client timed out and reversed before request arrived)
            if (txDb.get(txId) == TransactionStatus.REVERSED) {
                System.out.printf("[Downstream] Request rejected: Transaction %s was already REVERSED.%n", txId);
                return new PaymentResponse(txId, TransactionStatus.REVERSED, 
                        "Transaction rejected: already reversed", request.getAmount());
            }

            // Trigger failure injection
            failureInjector.injectFailure(request);

            // Simulate normal processing latency
            Thread.sleep(50 + (int)(Math.random() * 50));
            
            // Record success in ledger
            txDb.put(txId, TransactionStatus.SUCCESS);
            System.out.printf("[Downstream] Transaction %s processed successfully.%n", txId);
            
            return new PaymentResponse(txId, TransactionStatus.SUCCESS, "Processed", request.getAmount());
        });
    }

    /**
     * Reverses a transaction (compensating rollback).
     * If the transaction was not processed yet, registers a pre-emptive reversal.
     */
    public synchronized PaymentResponse reverse(String transactionId, double amount) {
        TransactionStatus current = txDb.get(transactionId);
        
        if (current == null) {
            // Pre-emptive reversal: request has not arrived yet.
            // Insert REVERSED to block any future late-arriving request.
            txDb.put(transactionId, TransactionStatus.REVERSED);
            System.out.printf("[Downstream] Pre-emptive reversal recorded for transaction %s.%n", transactionId);
            return new PaymentResponse(transactionId, TransactionStatus.REVERSED, 
                    "Pre-emptive reversal recorded", amount);
        }
        
        if (current == TransactionStatus.SUCCESS) {
            txDb.put(transactionId, TransactionStatus.REVERSED);
            System.out.printf("[Downstream] Transaction %s reversed in ledger.%n", transactionId);
            return new PaymentResponse(transactionId, TransactionStatus.REVERSED, 
                    "Reversal success", amount);
        }
        
        // Already failed or reversed: return status
        System.out.printf("[Downstream] Reversal for %s is no-op (current status is %s).%n", transactionId, current);
        return new PaymentResponse(transactionId, current, "Reversal no-op", amount);
    }

    public TransactionStatus getTransactionStatus(String transactionId) {
        return txDb.get(transactionId);
    }

    public void clear() {
        txDb.clear();
        idempotencyStore.clear();
    }
}
