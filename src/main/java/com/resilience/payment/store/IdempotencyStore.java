package com.resilience.payment.store;

import com.resilience.payment.model.PaymentResponse;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;

/**
 * An in-memory idempotency key store that prevents double processing.
 */
public class IdempotencyStore {

    private static class IdempotencyRecord {
        private PaymentResponse response;
        private boolean inProgress;
        private final long startTime;

        public IdempotencyRecord() {
            this.inProgress = true;
            this.startTime = System.currentTimeMillis();
            this.response = null;
        }

        public synchronized PaymentResponse getResponse() {
            return response;
        }

        public synchronized void setResponse(PaymentResponse response) {
            this.response = response;
        }

        public synchronized boolean isInProgress() {
            return inProgress;
        }

        public synchronized void setInProgress(boolean inProgress) {
            this.inProgress = inProgress;
        }

        public long getStartTime() {
            return startTime;
        }
    }

    private final ConcurrentHashMap<String, IdempotencyRecord> store = new ConcurrentHashMap<>();
    private final Runnable duplicateCallback;

    public IdempotencyStore(Runnable duplicateCallback) {
        this.duplicateCallback = duplicateCallback;
    }

    public IdempotencyStore() {
        this(() -> {});
    }

    /**
     * Executes the given action if the idempotency key is new.
     * If the key exists and processing is completed, returns the cached response.
     * If the key exists and processing is in-progress, blocks the thread until it finishes.
     */
    public PaymentResponse execute(String key, Callable<PaymentResponse> action) throws Exception {
        if (key == null) {
            return action.call();
        }

        IdempotencyRecord record = store.get(key);
        if (record != null) {
            synchronized (record) {
                while (record.isInProgress()) {
                    long elapsed = System.currentTimeMillis() - record.getStartTime();
                    long remainingWait = Math.max(1, 3000 - elapsed);
                    
                    System.out.printf("[Idempotency] Duplicate request for key %s is waiting for active execution (%d ms elapsed)...%n", key, elapsed);
                    record.wait(remainingWait);
                    
                    if (record.isInProgress() && (System.currentTimeMillis() - record.getStartTime() >= 3000)) {
                        throw new RuntimeException("Timeout waiting for concurrent execution of key: " + key);
                    }
                }
                
                System.out.printf("[Idempotency] Duplicate request detected. Returning cached response for key: %s%n", key);
                if (duplicateCallback != null) {
                    duplicateCallback.run();
                }
                return record.getResponse();
            }
        }

        // Try to insert new record
        IdempotencyRecord newRecord = new IdempotencyRecord();
        IdempotencyRecord existing = store.putIfAbsent(key, newRecord);
        if (existing != null) {
            // Lost the race, wait on existing record
            return execute(key, action);
        }

        PaymentResponse response = null;
        try {
            response = action.call();
            return response;
        } finally {
            synchronized (newRecord) {
                newRecord.setInProgress(false);
                newRecord.setResponse(response);
                newRecord.notifyAll();
            }
            // If processing failed (e.g. threw exception or response is null),
            // remove the record so that it can be retried.
            if (response == null) {
                store.remove(key);
            }
        }
    }

    public void remove(String key) {
        if (key != null) {
            store.remove(key);
        }
    }

    public void clear() {
        store.clear();
    }
}
