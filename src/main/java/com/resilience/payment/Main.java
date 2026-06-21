package com.resilience.payment;

import com.resilience.payment.breaker.CircuitBreaker;
import com.resilience.payment.failure.FailureConfig;
import com.resilience.payment.failure.FailureInjector;
import com.resilience.payment.failure.FailureMode;
import com.resilience.payment.model.PaymentRequest;
import com.resilience.payment.model.PaymentResponse;
import com.resilience.payment.processor.PaymentProcessor;
import com.resilience.payment.service.ClientPaymentService;
import com.resilience.payment.store.IdempotencyStore;
import com.resilience.payment.metrics.MetricsCollector;

import java.util.*;
import java.util.concurrent.*;

/**
 * Main orchestrator for running the Fault-Tolerant Payment Simulation.
 */
public class Main {
    public static void main(String[] args) {
        int concurrency = 50;
        int totalTransactions = 50;
        double failureRate = 0.20;
        long baseBackoff = 100;
        String failureModesArg = "none";

        // Parse command line arguments
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--concurrency":
                    concurrency = Integer.parseInt(args[++i]);
                    break;
                case "--transactions":
                    totalTransactions = Integer.parseInt(args[++i]);
                    break;
                case "--failure-rate":
                    failureRate = Double.parseDouble(args[++i]);
                    break;
                case "--failure-mode":
                    failureModesArg = args[++i].toLowerCase();
                    break;
                case "--base-backoff":
                    baseBackoff = Long.parseLong(args[++i]);
                    break;
                case "--help":
                case "-h":
                    printHelp();
                    return;
                default:
                    System.err.println("Unknown option: " + args[i]);
                    printHelp();
                    System.exit(1);
            }
        }

        System.out.println("======================================================================");
        System.out.println("          STARTING FAULT-TOLERANT PAYMENT SIMULATION ENGINE");
        System.out.println("======================================================================");
        System.out.printf("Concurrency Level:        %d%n", concurrency);
        System.out.printf("Total Base Transactions:  %d%n", totalTransactions);
        System.out.printf("Failure Injection Rate:   %.2f%%%n", failureRate * 100);
        System.out.printf("Exponential Base Backoff: %d ms%n", baseBackoff);
        System.out.printf("Active Failure Modes:     %s%n", failureModesArg);
        System.out.println("======================================================================");

        // Initialize Metrics
        MetricsCollector metrics = new MetricsCollector();

        // Parse and configure failure modes
        FailureConfig failureConfig = new FailureConfig();
        failureConfig.setFailureRate(failureRate);
        boolean duplicateModeEnabled = false;

        if (!"none".equals(failureModesArg)) {
            String[] modes = failureModesArg.split(",");
            for (String modeStr : modes) {
                modeStr = modeStr.trim();
                if ("all".equals(modeStr)) {
                    for (FailureMode fm : FailureMode.values()) {
                        failureConfig.enableMode(fm);
                    }
                    duplicateModeEnabled = true;
                } else {
                    try {
                        FailureMode fm = FailureMode.valueOf(modeStr.toUpperCase());
                        if (fm == FailureMode.DUPLICATE_REQUEST) {
                            duplicateModeEnabled = true;
                            failureConfig.enableMode(fm);
                        } else {
                            failureConfig.enableMode(fm);
                        }
                    } catch (IllegalArgumentException e) {
                        System.err.printf("Invalid failure mode: %s. Ignoring.%n", modeStr);
                    }
                }
            }
        }

        // Initialize Services
        FailureInjector failureInjector = new FailureInjector(failureConfig);
        IdempotencyStore idempotencyStore = new IdempotencyStore(metrics::incrementDuplicateDetections);
        PaymentProcessor processor = new PaymentProcessor(idempotencyStore, failureInjector);
        CircuitBreaker circuitBreaker = new CircuitBreaker("AcquirerGateway", 10, 0.5, 2000, 3, 5, metrics::incrementCircuitBreakerTrips);

        // Executors
        // 1. Thread pool to handle the asynchronous network call timeouts
        ExecutorService processorExecutor = Executors.newFixedThreadPool(concurrency * 3);
        // 2. Thread pool to run the client session simulator threads
        ExecutorService clientExecutor = Executors.newFixedThreadPool(concurrency);

        ClientPaymentService paymentService = new ClientPaymentService(
                processor, circuitBreaker, metrics, processorExecutor, baseBackoff
        );

        List<Callable<Void>> tasks = new ArrayList<>();
        Random random = new Random();

        // Create transaction tasks
        for (int i = 1; i <= totalTransactions; i++) {
            final String txId = "TX-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
            final String idempotencyKey = "IK-" + txId;
            final double amount = 10.0 + random.nextInt(90);

            // Principal Transaction Task
            tasks.add(() -> {
                PaymentRequest req = new PaymentRequest(txId, idempotencyKey, amount);
                PaymentResponse res = paymentService.executePayment(req);
                System.out.printf("[Simulator] Task Completed: Tx %s -> %s (%s)%n", 
                        txId, res.getStatus(), res.getMessage());
                return null;
            });

            // Duplicate request simulation if enabled (duplicate ~20% of calls)
            if (duplicateModeEnabled && random.nextDouble() < 0.20) {
                tasks.add(() -> {
                    // Sleep brief randomized delay (e.g. 5-30ms) to simulate concurrent race
                    Thread.sleep(5 + random.nextInt(25));
                    PaymentRequest dupReq = new PaymentRequest(txId, idempotencyKey, amount);
                    System.out.printf("[Simulator] Sending DUPLICATE request concurrently for key %s...%n", idempotencyKey);
                    PaymentResponse res = paymentService.executePayment(dupReq);
                    System.out.printf("[Simulator] Duplicate Task Completed: Tx %s -> %s (%s)%n", 
                            txId, res.getStatus(), res.getMessage());
                    return null;
                });
            }
        }

        long simStart = System.currentTimeMillis();

        try {
            // Run all simulator tasks concurrently
            List<Future<Void>> futures = clientExecutor.invokeAll(tasks);
            for (Future<Void> f : futures) {
                f.get(); // Join all threads
            }
        } catch (InterruptedException | ExecutionException e) {
            System.err.println("Simulation run failed or interrupted: " + e.getMessage());
            e.printStackTrace();
        } finally {
            // Clean up pools
            clientExecutor.shutdown();
            processorExecutor.shutdown();
            try {
                clientExecutor.awaitTermination(5, TimeUnit.SECONDS);
                processorExecutor.awaitTermination(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        long simDuration = System.currentTimeMillis() - simStart;
        System.out.printf("Simulation ended in %d ms.%n", simDuration);

        // Display results
        metrics.printReport();
    }

    private static void printHelp() {
        System.out.println("Usage: java -cp bin com.resilience.payment.Main [options]");
        System.out.println("Options:");
        System.out.println("  --concurrency <int>       Number of concurrent client worker threads (default 50)");
        System.out.println("  --transactions <int>      Number of base transactions to generate (default 50)");
        System.out.println("  --failure-rate <double>   Downstream call failure probability, e.g. 0.20 for 20% (default 0.20)");
        System.out.println("  --failure-mode <modes>    Comma-separated: timeout, partial_send, api_drop, retry_storm, duplicate_request, all, none (default none)");
        System.out.println("  --base-backoff <long>     Client exponential backoff base delay in ms (default 100)");
        System.out.println("  --help                    Print this help menu");
    }
}
