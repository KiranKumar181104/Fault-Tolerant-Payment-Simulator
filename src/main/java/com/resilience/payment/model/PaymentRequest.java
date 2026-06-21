package com.resilience.payment.model;

/**
 * Represents a payment transaction request.
 */
public class PaymentRequest {
    private final String transactionId;
    private final String idempotencyKey;
    private final double amount;
    private boolean isRetry;

    public PaymentRequest(String transactionId, String idempotencyKey, double amount) {
        this.transactionId = transactionId;
        this.idempotencyKey = idempotencyKey;
        this.amount = amount;
        this.isRetry = false;
    }

    public String getTransactionId() {
        return transactionId;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public double getAmount() {
        return amount;
    }

    public boolean isRetry() {
        return isRetry;
    }

    public void setRetry(boolean retry) {
        isRetry = retry;
    }

    @Override
    public String toString() {
        return "PaymentRequest{" +
                "transactionId='" + transactionId + '\'' +
                ", idempotencyKey='" + idempotencyKey + '\'' +
                ", amount=" + amount +
                ", isRetry=" + isRetry +
                '}';
    }
}
