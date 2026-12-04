package io.github.zhoubiao188.llmrouter;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ModelRouterTest {

    private final ModelRouter router = new ModelRouter();

    @Test
    void routesByTaskType() {
        assertEquals(ModelTier.LITE, router.initialTier(request(TaskType.FAQ, ModelTier.PRO)));
        assertEquals(ModelTier.LITE, router.initialTier(request(TaskType.CLASSIFY, ModelTier.PRO)));
        assertEquals(ModelTier.STANDARD, router.initialTier(request(TaskType.EXTRACT, ModelTier.PRO)));
        assertEquals(ModelTier.STANDARD, router.initialTier(request(TaskType.WRITING, ModelTier.PRO)));
        assertEquals(ModelTier.PRO, router.initialTier(request(TaskType.REASONING, ModelTier.PRO)));
    }

    @Test
    void respectsMaxTier() {
        assertEquals(ModelTier.LITE, router.initialTier(request(TaskType.REASONING, ModelTier.LITE)));
        assertEquals(ModelTier.STANDARD, router.initialTier(request(TaskType.REASONING, ModelTier.STANDARD)));
    }

    @Test
    void fixedTierOverridesRulesForBenchmarks() {
        ModelRouter fixed = new ModelRouter(ModelTier.PRO);
        assertEquals(ModelTier.PRO, fixed.initialTier(request(TaskType.FAQ, ModelTier.PRO)));
    }

    private static LlmRequest request(TaskType type, ModelTier maxTier) {
        return new LlmRequest("t", type, "问题", "v1", false, maxTier, 0.01);
    }
}
