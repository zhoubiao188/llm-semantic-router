package io.github.zhoubiao188.llmrouter;

/**
 * 分级路由：按任务类型选默认档位，并尊重调用方设置的 maxTier。
 * fixedTier 用于基准对照（强制所有请求走同一档位）。
 */
public class ModelRouter {

    private final ModelTier fixedTier;

    public ModelRouter() {
        this(null);
    }

    public ModelRouter(ModelTier fixedTier) {
        this.fixedTier = fixedTier;
    }

    public ModelTier initialTier(LlmRequest request) {
        ModelTier base = fixedTier != null ? fixedTier : switch (request.taskType()) {
            case FAQ, CLASSIFY -> ModelTier.LITE;
            case EXTRACT, WRITING -> ModelTier.STANDARD;
            case REASONING -> ModelTier.PRO;
        };
        return base.ordinal() <= request.maxTier().ordinal() ? base : request.maxTier();
    }
}
