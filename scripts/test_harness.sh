#!/bin/bash

# Exit on first command failure
set -e

# Base directories
PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
BIN_DIR="$PROJECT_DIR/bin"
SRC_DIR="$PROJECT_DIR/src/main/java"
LOG_DIR="$PROJECT_DIR/logs"

mkdir -p "$BIN_DIR"
mkdir -p "$LOG_DIR"

echo "======================================================================"
echo "          PAYMENT SIMULATION ENGINE TEST HARNESS"
echo "======================================================================"

# 1. Compile Java Code
echo "Compiling Java source code..."
javac -d "$BIN_DIR" -sourcepath "$SRC_DIR" "$SRC_DIR/com/resilience/payment/Main.java"
echo "Compilation successful!"
echo "======================================================================"

# Helper function to run a test and parse results
# Args: test_name main_args target_success_rate expect_cb_trips expect_duplicates
run_test_case() {
    local name="$1"
    local args="$2"
    local target_success="$3"
    local expect_cb="$4" # 'any' or 'zero'
    local expect_dup="$5" # 'any' or 'zero'
    
    local log_file="$LOG_DIR/${name// /_}.log"
    
    echo "Running Test Case: $name..."
    echo "Command: java -cp \"$BIN_DIR\" com.resilience.payment.Main $args"
    
    # Run the Java simulation
    java -cp "$BIN_DIR" com.resilience.payment.Main $args > "$log_file" 2>&1 || true
    
    # Parse metrics
    local total_tx=$(grep "^TOTAL_TX=" "$log_file" | cut -d'=' -f2 || echo 0)
    local success_tx=$(grep "^SUCCESS_TX=" "$log_file" | cut -d'=' -f2 || echo 0)
    local failed_tx=$(grep "^FAILED_TX=" "$log_file" | cut -d'=' -f2 || echo 0)
    local reversed_tx=$(grep "^REVERSED_TX=" "$log_file" | cut -d'=' -f2 || echo 0)
    local retries=$(grep "^RETRIES=" "$log_file" | cut -d'=' -f2 || echo 0)
    local cb_trips=$(grep "^CB_TRIPS=" "$log_file" | cut -d'=' -f2 || echo 0)
    local rollbacks=$(grep "^ROLLBACKS=" "$log_file" | cut -d'=' -f2 || echo 0)
    local duplicates=$(grep "^DUPLICATE_DETECTIONS=" "$log_file" | cut -d'=' -f2 || echo 0)
    local success_rate=$(grep "^SUCCESS_RATE=" "$log_file" | cut -d'=' -f2 || echo 0.0)
    local integrity_rate=$(grep "^INTEGRITY_RATE=" "$log_file" | cut -d'=' -f2 || echo 0.0)
    
    echo "--- Results ---"
    echo "  Total TX:             $total_tx"
    echo "  Success Rate:         $success_rate%"
    echo "  System Integrity:     $integrity_rate%"
    echo "  Retries:              $retries"
    echo "  Circuit Breaker Trips:$cb_trips"
    echo "  Rollbacks:            $rollbacks"
    echo "  Duplicate Detections: $duplicates"
    
    # Validate success rate
    local success_rate_int=$(echo "$success_rate" | cut -d'.' -f1)
    local target_success_int=$(echo "$target_success" | cut -d'.' -f1)
    
    local status="PASS"
    
    if [ "$success_rate_int" -lt "$target_success_int" ]; then
        echo "  [FAIL] Success rate $success_rate% is below target $target_success%"
        status="FAIL"
    fi
    
    if [ "$expect_cb" == "zero" ] && [ "$cb_trips" -ne 0 ]; then
        echo "  [FAIL] Expected 0 circuit breaker trips, but got $cb_trips"
        status="FAIL"
    fi
    
    if [ "$expect_cb" == "any" ] && [ "$cb_trips" -eq 0 ]; then
        echo "  [FAIL] Expected circuit breaker trips, but got 0"
        status="FAIL"
    fi
    
    if [ "$expect_dup" == "any" ] && [ "$duplicates" -eq 0 ]; then
        echo "  [FAIL] Expected duplicate detections, but got 0"
        status="FAIL"
    fi
    
    if [ "$status" == "PASS" ]; then
        echo "  STATUS: [PASS]"
        echo "======================================================================"
        return 0
    else
        echo "  STATUS: [FAIL]"
        echo "======================================================================"
        return 1
    fi
}

# Run the 5 failure mode test cases + baseline
failures=0

# Test Case 1: Baseline
run_test_case "Baseline (No Failures)" "--concurrency 50 --transactions 50 --failure-mode none" "100.0" "zero" "zero" || failures=$((failures + 1))

# Test Case 2: Timeout (SLA & Retry resilience)
run_test_case "Timeout Mode (SLA & Retries)" "--concurrency 50 --transactions 50 --failure-mode timeout --failure-rate 0.20 --base-backoff 50" "98.0" "zero" "zero" || failures=$((failures + 1))

# Test Case 3: API Drop (Network drop & Retries)
run_test_case "API Drop Mode" "--concurrency 50 --transactions 50 --failure-mode api_drop --failure-rate 0.20 --base-backoff 50" "98.0" "zero" "zero" || failures=$((failures + 1))

# Test Case 4: Partial Send (Malformed data & Retries)
run_test_case "Partial Send Mode" "--concurrency 50 --transactions 50 --failure-mode partial_send --failure-rate 0.20 --base-backoff 50" "98.0" "zero" "zero" || failures=$((failures + 1))

# Test Case 5: Duplicate Request (Idempotency)
# We expect success rate to be 100% for duplicate keys, and duplicate detections to be > 0.
run_test_case "Duplicate Request Mode" "--concurrency 50 --transactions 50 --failure-mode duplicate_request --failure-rate 0.20 --base-backoff 50" "100.0" "zero" "any" || failures=$((failures + 1))

# Test Case 6: Retry Storm & Circuit Breaker
# Highly failing acquirer trips circuit breaker. Success rate might be low, but we expect CB trips.
run_test_case "Retry Storm & Circuit Breaker" "--concurrency 10 --transactions 20 --failure-mode retry_storm,api_drop --failure-rate 0.95 --base-backoff 50" "0.0" "any" "zero" || failures=$((failures + 1))

echo "======================================================================"
if [ "$failures" -eq 0 ]; then
    echo "  ALL TEST CASES PASSED SUCCESSFULLY!"
    exit 0
else
    echo "  $failures TEST CASE(S) FAILED. Please inspect the log files in $LOG_DIR."
    exit 1
fi
echo "======================================================================"
