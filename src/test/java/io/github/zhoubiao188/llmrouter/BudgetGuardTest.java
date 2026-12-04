package io.github.zhoubiao188.llmrouter;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BudgetGuardTest {

    @Test
    void enforcesPerRequestAndTotalBudget() {
        BudgetGuard budget = new BudgetGuard(1.0);

        assertTrue(budget.canAfford(0.01, 0.02));
        assertFalse(budget.canAfford(0.03, 0.02));
        assertFalse(budget.canAfford(1.01, 2.0));

        budget.record(0.60);
        assertEquals(0.60, budget.spentUsd(), 1e-9);
        assertEquals(0.40, budget.remainingUsd(), 1e-9);
        assertTrue(budget.canAfford(0.30, 0.50));
        assertFalse(budget.canAfford(0.50, 0.60));
    }

    @Test
    void negativeCostIsIgnored() {
        BudgetGuard budget = new BudgetGuard(1.0);
        budget.record(-0.1);
        assertEquals(0.0, budget.spentUsd(), 1e-9);
    }
}
