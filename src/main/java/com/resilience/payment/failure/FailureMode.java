package com.resilience.payment.failure;

/**
 * Defines the types of failure modes that can be injected.
 */
public enum FailureMode {
    /** Simulates downstream latency exceeding the SLA (e.g. sleep 5s). */
    TIMEOUT,
    
    /** Simulates malformed or incomplete request data sent over the wire. */
    PARTIAL_SEND,
    
    /** Simulates a sudden mid-request connection failure (connection reset). */
    API_DROP,
    
    /** Simulates downstream performance degradation due to a flood of client retries. */
    RETRY_STORM,
    
    /** Simulates client duplicate requests with the same idempotency token. */
    DUPLICATE_REQUEST
}
