package com.resilience.payment.failure;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;

/**
 * Stores simulation parameters for injecting failures.
 */
public class FailureConfig {
    private final Set<FailureMode> activeModes = Collections.synchronizedSet(EnumSet.noneOf(FailureMode.class));
    private volatile double failureRate = 0.20; // 20% by default

    public void enableMode(FailureMode mode) {
        activeModes.add(mode);
    }

    public void disableMode(FailureMode mode) {
        activeModes.remove(mode);
    }

    public boolean isModeEnabled(FailureMode mode) {
        return activeModes.contains(mode);
    }

    public Set<FailureMode> getActiveModes() {
        return activeModes;
    }

    public double getFailureRate() {
        return failureRate;
    }

    public void setFailureRate(double failureRate) {
        this.failureRate = failureRate;
    }

    @Override
    public String toString() {
        return "FailureConfig{" +
                "activeModes=" + activeModes +
                ", failureRate=" + failureRate +
                '}';
    }
}
