package com.resilience.payment.failure;

import com.resilience.payment.model.PaymentRequest;
import java.io.IOException;
import java.net.SocketException;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Handles logic for injecting simulated failures on requests.
 */
public class FailureInjector {
    private final FailureConfig config;
    private final Random random = new Random();

    public FailureInjector(FailureConfig config) {
        this.config = config;
    }

    /**
     * Inspects active failure configurations and potentially injects latency or throws exceptions.
     */
    public void injectFailure(PaymentRequest request) throws Exception {
        if (config.getActiveModes().isEmpty()) {
            return;
        }

        // 1. RETRY_STORM handling: If active and the request is a retry, degrade downstream immediately
        if (config.isModeEnabled(FailureMode.RETRY_STORM) && request.isRetry()) {
            System.out.printf("[Downstream] RETRY STORM: Retried request %s detected. Resource degraded (1s delay, 80%% failure rate).%n", 
                    request.getTransactionId());
            Thread.sleep(1000); // Downstream database/CPU thrashing delay
            if (random.nextDouble() < 0.80) {
                throw new IOException("Processor Overloaded: Too many concurrent retries (Retry Storm)");
            }
        }

        // 2. Generic failure injection check based on configured rate
        if (random.nextDouble() >= config.getFailureRate()) {
            return;
        }

        // Extract candidate modes to inject (exclude duplicate request which is client-driven)
        List<FailureMode> targetModes = new ArrayList<>(config.getActiveModes());
        targetModes.remove(FailureMode.DUPLICATE_REQUEST);
        
        if (targetModes.isEmpty()) {
            return;
        }

        // Pick one failure mode randomly from enabled modes
        FailureMode mode = targetModes.get(random.nextInt(targetModes.size()));

        switch (mode) {
            case TIMEOUT:
                System.out.printf("[Downstream] Injected TIMEOUT on request %s. Sleeping 5000ms...%n", 
                        request.getTransactionId());
                Thread.sleep(5000);
                System.out.printf("[Downstream] TIMEOUT finished sleep for %s.%n", request.getTransactionId());
                break;
            case PARTIAL_SEND:
                System.out.printf("[Downstream] Injected PARTIAL_SEND on request %s.%n", request.getTransactionId());
                throw new IllegalArgumentException("Incomplete request data packet (Partial Send)");
            case API_DROP:
                int sleepBeforeDrop = 50 + random.nextInt(100);
                System.out.printf("[Downstream] Injected API_DROP on request %s. Simulating network drop after %d ms...%n", 
                        request.getTransactionId(), sleepBeforeDrop);
                Thread.sleep(sleepBeforeDrop);
                throw new SocketException("Connection reset mid-stream: Socket closed (API Drop)");
            default:
                break;
        }
    }
}
