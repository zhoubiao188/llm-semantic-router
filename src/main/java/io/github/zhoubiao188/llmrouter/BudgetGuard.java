package io.github.zhoubiao188.llmrouter;

/**
 * 成本护栏：请求前估算，请求后记账。
 * 支持“单次上限”和“整批预算”两个维度，防止 Agent 循环把预算跑穿。
 */
public final class BudgetGuard {

    private final double totalBudgetUsd;
    private double spentUsd;

    public BudgetGuard(double totalBudgetUsd) {
        if (totalBudgetUsd <= 0) {
            throw new IllegalArgumentException("totalBudgetUsd must be positive");
        }
        this.totalBudgetUsd = totalBudgetUsd;
    }

    public synchronized boolean canAfford(double estimatedCostUsd, double perRequestCapUsd) {
        return estimatedCostUsd <= perRequestCapUsd
                && spentUsd + estimatedCostUsd <= totalBudgetUsd;
    }

    public synchronized void record(double costUsd) {
        spentUsd += Math.max(0.0, costUsd);
    }

    public synchronized double spentUsd() {
        return spentUsd;
    }

    public synchronized double remainingUsd() {
        return Math.max(0.0, totalBudgetUsd - spentUsd);
    }

    public double totalBudgetUsd() {
        return totalBudgetUsd;
    }
}
