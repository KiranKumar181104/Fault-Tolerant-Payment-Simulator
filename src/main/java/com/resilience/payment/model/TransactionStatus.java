package com.resilience.payment.model;

/**
 * Represents the final or intermediate status of a payment transaction.
 */
public enum TransactionStatus {
    /** Payment processed successfully. */
    SUCCESS,
    
    /** Payment failed permanently or couldn't be completed. */
    FAILED,
    
    /** Transaction timed out or failed and was successfully rolled back/reversed. */
    REVERSED,
    
    /** Transaction is currently being processed (used for idempotency lock state). */
    IN_PROGRESS
}
