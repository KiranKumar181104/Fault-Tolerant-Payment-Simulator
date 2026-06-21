package com.resilience.payment.metrics;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * Thread-safe collector for transaction and system metrics.
 */
public class MetricsCollector {
    private final AtomicInteger totalTransactions = new AtomicInteger(0);
    private final AtomicInteger successfulTransactions = new AtomicInteger(0);
    private final AtomicInteger failedTransactions = new AtomicInteger(0);
    private final AtomicInteger reversedTransactions = new AtomicInteger(0);
    private final AtomicInteger totalRetries = new AtomicInteger(0);
    private final AtomicInteger circuitBreakerTrips = new AtomicInteger(0);
    private final AtomicInteger rollbacks = new AtomicInteger(0);
    private final AtomicInteger duplicateDetections = new AtomicInteger(0);

    public void incrementTotalTransactions() { totalTransactions.incrementAndGet(); }
    public void incrementSuccessfulTransactions() { successfulTransactions.incrementAndGet(); }
    public void incrementFailedTransactions() { failedTransactions.incrementAndGet(); }
    public void incrementReversedTransactions() { reversedTransactions.incrementAndGet(); }
    public void incrementTotalRetries() { totalRetries.incrementAndGet(); }
    public void incrementCircuitBreakerTrips() { circuitBreakerTrips.incrementAndGet(); }
    public void incrementRollbacks() { rollbacks.incrementAndGet(); }
    public void incrementDuplicateDetections() { duplicateDetections.incrementAndGet(); }

    public int getTotalTransactions() { return totalTransactions.get(); }
    public int getSuccessfulTransactions() { return successfulTransactions.get(); }
    public int getFailedTransactions() { return failedTransactions.get(); }
    public int getReversedTransactions() { return reversedTransactions.get(); }
    public int getTotalRetries() { return totalRetries.get(); }
    public int getCircuitBreakerTrips() { return circuitBreakerTrips.get(); }
    public int getRollbacks() { return rollbacks.get(); }
    public int getDuplicateDetections() { return duplicateDetections.get(); }

    /**
     * Prints a user-friendly report and a machine-parseable report.
     */
    public void printReport() {
        int total = totalTransactions.get();
        int success = successfulTransactions.get();
        int failed = failedTransactions.get();
        int reversed = reversedTransactions.get();
        double successRate = total == 0 ? 0.0 : (double) success / total * 100.0;
        double integrityRate = total == 0 ? 0.0 : (double) (success + reversed) / total * 100.0;

        System.out.println("========================================");
        System.out.println("     PAYMENT SIMULATION METRICS REPORT");
        System.out.println("========================================");
        System.out.printf("Total Transactions:         %d%n", total);
        System.out.printf("Successful Transactions:    %d%n", success);
        System.out.printf("Failed Transactions:        %d%n", failed);
        System.out.printf("Reversed Transactions:      %d%n", reversed);
        System.out.printf("Total Retries:              %d%n", totalRetries.get());
        System.out.printf("Circuit Breaker Trips:      %d%n", circuitBreakerTrips.get());
        System.out.printf("Rollbacks Triggered:        %d%n", rollbacks.get());
        System.out.printf("Duplicate Detections:       %d%n", duplicateDetections.get());
        System.out.printf("Success Rate:               %.2f%%%n", successRate);
        System.out.printf("System Integrity Rate:      %.2f%%%n", integrityRate);
        System.out.println("========================================");
        
        // Machine parseable key-value format for Bash scripts
        System.out.println("[RAW_METRICS_START]");
        System.out.printf("TOTAL_TX=%d%n", total);
        System.out.printf("SUCCESS_TX=%d%n", success);
        System.out.printf("FAILED_TX=%d%n", failed);
        System.out.printf("REVERSED_TX=%d%n", reversed);
        System.out.printf("RETRIES=%d%n", totalRetries.get());
        System.out.printf("CB_TRIPS=%d%n", circuitBreakerTrips.get());
        System.out.printf("ROLLBACKS=%d%n", rollbacks.get());
        System.out.printf("DUPLICATE_DETECTIONS=%d%n", duplicateDetections.get());
        System.out.printf("SUCCESS_RATE=%.2f%n", successRate);
        System.out.printf("INTEGRITY_RATE=%.2f%n", integrityRate);
        System.out.println("[RAW_METRICS_END]");
    }
}
