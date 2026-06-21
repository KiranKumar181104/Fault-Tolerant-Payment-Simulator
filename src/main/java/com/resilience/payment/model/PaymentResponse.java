package com.resilience.payment.model;

/**
 * Represents the response returned by the payment processor.
 */
public class PaymentResponse {
    private final String transactionId;
    private final TransactionStatus status;
    private final String message;
    private final double amount;

    public PaymentResponse(String transactionId, TransactionStatus status, String message, double amount) {
        this.transactionId = transactionId;
        this.status = status;
        this.message = message;
        this.amount = amount;
    }

    public String getTransactionId() {
        return transactionId;
    }

    public TransactionStatus getStatus() {
        return status;
    }

    public String getMessage() {
        return message;
    }

    public double getAmount() {
        return amount;
    }

    @Override
    public String toString() {
        return "PaymentResponse{" +
                "transactionId='" + transactionId + '\'' +
                ", status=" + status +
                ", message='" + message + '\'' +
                ", amount=" + amount +
                '}';
    }
}
