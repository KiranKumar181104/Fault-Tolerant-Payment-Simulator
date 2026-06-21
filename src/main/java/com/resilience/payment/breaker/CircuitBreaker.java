package com.resilience.payment.breaker;

import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * A thread-safe Circuit Breaker implementation using a sliding window of request outcomes.
 */
public class CircuitBreaker {

    public enum State {
        CLOSED,
        OPEN,
        HALF_OPEN
    }

    private final String name;
    private final int windowSize;
    private final double failureRateThreshold; // e.g. 0.5 for 50%
    private final long cooldownPeriodMs;
    private final int halfOpenSuccessThreshold;
    private final int minRequestsForThreshold;

    private final AtomicReference<State> state = new AtomicReference<>(State.CLOSED);
    private final Queue<Boolean> window = new ConcurrentLinkedQueue<>();
    private final AtomicInteger consecutiveSuccesses = new AtomicInteger(0);
    private final AtomicInteger tripCount = new AtomicInteger(0);
    
    private volatile long lastStateTransitionTime = System.currentTimeMillis();

    private final Runnable tripListener;

    public CircuitBreaker(String name, int windowSize, double failureRateThreshold, 
                          long cooldownPeriodMs, int halfOpenSuccessThreshold, int minRequestsForThreshold,
                          Runnable tripListener) {
        this.name = name;
        this.windowSize = windowSize;
        this.failureRateThreshold = failureRateThreshold;
        this.cooldownPeriodMs = cooldownPeriodMs;
        this.halfOpenSuccessThreshold = halfOpenSuccessThreshold;
        this.minRequestsForThreshold = minRequestsForThreshold;
        this.tripListener = tripListener;
    }

    public CircuitBreaker(String name, int windowSize, double failureRateThreshold, 
                          long cooldownPeriodMs, int halfOpenSuccessThreshold, int minRequestsForThreshold) {
        this(name, windowSize, failureRateThreshold, cooldownPeriodMs, halfOpenSuccessThreshold, minRequestsForThreshold, () -> {});
    }

    public CircuitBreaker(String name) {
        this(name, 10, 0.5, 2000, 3, 5);
    }

    /**
     * Checks if a request is allowed to proceed.
     * If the circuit is OPEN but the cooldown period has elapsed, it transitions to HALF_OPEN.
     */
    public boolean allowRequest() {
        State currentState = state.get();
        if (currentState == State.OPEN) {
            long now = System.currentTimeMillis();
            if (now - lastStateTransitionTime >= cooldownPeriodMs) {
                // Double check transition to prevent race conditions
                synchronized (this) {
                    if (state.get() == State.OPEN && (System.currentTimeMillis() - lastStateTransitionTime >= cooldownPeriodMs)) {
                        transitionTo(State.HALF_OPEN);
                        return true;
                    }
                }
            }
            return false;
        }
        return true;
    }

    /**
     * Records a successful execution.
     */
    public synchronized void recordSuccess() {
        State currentState = state.get();
        if (currentState == State.HALF_OPEN) {
            int successes = consecutiveSuccesses.incrementAndGet();
            System.out.printf("[%s CB] HALF_OPEN consecutive success: %d/%d%n", name, successes, halfOpenSuccessThreshold);
            if (successes >= halfOpenSuccessThreshold) {
                transitionTo(State.CLOSED);
            }
        } else if (currentState == State.CLOSED) {
            recordInWindow(true);
        }
    }

    /**
     * Records a failed execution.
     */
    public synchronized void recordFailure() {
        State currentState = state.get();
        if (currentState == State.HALF_OPEN) {
            System.out.printf("[%s CB] Request failed in HALF_OPEN. Trip back to OPEN.%n", name);
            transitionTo(State.OPEN);
        } else if (currentState == State.CLOSED) {
            recordInWindow(false);
            checkFailureThreshold();
        } else if (currentState == State.OPEN) {
            // Under concurrent circumstances, an in-flight request might fail after transition to OPEN.
            // Just update the transition time to maintain cooldown.
            lastStateTransitionTime = System.currentTimeMillis();
        }
    }

    private void recordInWindow(boolean success) {
        window.add(success);
        if (window.size() > windowSize) {
            window.poll();
        }
    }

    private void checkFailureThreshold() {
        int totalRequests = window.size();
        if (totalRequests < minRequestsForThreshold) {
            return;
        }
        
        long failures = window.stream().filter(success -> !success).count();
        double failureRate = (double) failures / totalRequests;
        
        if (failureRate >= failureRateThreshold) {
            System.out.printf("[%s CB] Failure rate %.2f%% (%d/%d) exceeds threshold %.2f%%. Tripping circuit!%n",
                    name, failureRate * 100, failures, totalRequests, failureRateThreshold * 100);
            transitionTo(State.OPEN);
        }
    }

    private void transitionTo(State newState) {
        State oldState = state.getAndSet(newState);
        lastStateTransitionTime = System.currentTimeMillis();
        
        if (newState == State.OPEN) {
            tripCount.incrementAndGet();
            if (tripListener != null) {
                tripListener.run();
            }
        }
        
        if (newState == State.HALF_OPEN) {
            consecutiveSuccesses.set(0);
        }
        
        if (newState == State.CLOSED) {
            window.clear();
            consecutiveSuccesses.set(0);
        }
        
        System.out.printf("[%s CB] State transitioned: %s -> %s%n", name, oldState, newState);
    }

    public State getState() {
        return state.get();
    }

    public int getTripCount() {
        return tripCount.get();
    }

    public String getName() {
        return name;
    }
}
