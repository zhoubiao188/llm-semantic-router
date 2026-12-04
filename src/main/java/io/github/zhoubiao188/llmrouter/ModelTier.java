package io.github.zhoubiao188.llmrouter;

/**
 * 模型档位。价格、延迟、能力依次上升。
 */
public enum ModelTier {
    LITE,
    STANDARD,
    PRO;

    /** 下一档；已是最高档时返回 null。 */
    public ModelTier next() {
        return switch (this) {
            case LITE -> STANDARD;
            case STANDARD -> PRO;
            case PRO -> null;
        };
    }

    public boolean atLeast(ModelTier other) {
        return ordinal() >= other.ordinal();
    }
}
