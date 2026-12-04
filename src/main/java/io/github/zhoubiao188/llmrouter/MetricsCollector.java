package io.github.zhoubiao188.llmrouter;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 线程安全的运行指标：调用次数、缓存命中、token、成本、延迟分位数、成功率。
 * 生产可直接把这些数字打到 Micrometer / Prometheus。
 */
public final class MetricsCollector {

    private long requests;
    private long llmCalls;
    private long liteCalls;
    private long standardCalls;
    private long proCalls;
    private long exactHits;
    private long semanticHits;
    private long invalidOutputs;
    private long transportErrors;
    private long escalations;
    private long failures;
    private long successes;
    private long inputTokens;
    private long outputTokens;
    private double costUsd;
    private double savedUsd;
    private final List<Long> latencies = new ArrayList<>();

    public synchronized void requestStarted() {
        requests++;
    }

    public synchronized void llmCalled(LlmResponse response) {
        llmCalls++;
        switch (response.tier()) {
            case LITE -> liteCalls++;
            case STANDARD -> standardCalls++;
            case PRO -> proCalls++;
        }
        inputTokens += response.inputTokens();
        outputTokens += response.outputTokens();
    }

    public synchronized void cost(double usd) {
        costUsd += usd;
    }

    public synchronized void savedCost(double usd) {
        savedUsd += usd;
    }

    public synchronized void cacheHit(boolean exact) {
        if (exact) {
            exactHits++;
        } else {
            semanticHits++;
        }
    }

    public synchronized void invalidOutput() {
        invalidOutputs++;
    }

    public synchronized void transportError() {
        transportErrors++;
    }

    public synchronized void escalation() {
        escalations++;
    }

    public synchronized void success() {
        successes++;
    }

    public synchronized void failure() {
        failures++;
    }

    public synchronized void requestFinished(long latencyMs) {
        latencies.add(Math.max(0L, latencyMs));
    }

    public synchronized Snapshot snapshot() {
        List<Long> sorted = new ArrayList<>(latencies);
        Collections.sort(sorted);
        long p50 = percentile(sorted, 0.50);
        long p95 = percentile(sorted, 0.95);
        double avg = sorted.isEmpty() ? 0.0 : sorted.stream().mapToLong(Long::longValue).average().orElse(0.0);
        long cacheHits = exactHits + semanticHits;
        double hitRate = requests == 0 ? 0.0 : (double) cacheHits / requests;
        double validRate = requests == 0 ? 0.0 : (double) successes / requests;
        return new Snapshot(requests, llmCalls, liteCalls, standardCalls, proCalls,
                exactHits, semanticHits, cacheHits, hitRate, invalidOutputs, transportErrors,
                escalations, successes, failures, inputTokens, outputTokens,
                costUsd, savedUsd, p50, p95, avg, validRate);
    }

    private static long percentile(List<Long> sorted, double p) {
        if (sorted.isEmpty()) {
            return 0L;
        }
        int idx = (int) Math.ceil(p * sorted.size()) - 1;
        idx = Math.max(0, Math.min(sorted.size() - 1, idx));
        return sorted.get(idx);
    }

    public record Snapshot(
            long requests,
            long llmCalls,
            long liteCalls,
            long standardCalls,
            long proCalls,
            long exactHits,
            long semanticHits,
            long cacheHits,
            double cacheHitRate,
            long invalidOutputs,
            long transportErrors,
            long escalations,
            long successes,
            long failures,
            long inputTokens,
            long outputTokens,
            double costUsd,
            double savedUsd,
            long p50LatencyMs,
            long p95LatencyMs,
            double avgLatencyMs,
            double validRate) {
    }
}
