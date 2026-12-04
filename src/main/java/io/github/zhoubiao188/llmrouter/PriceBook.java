package io.github.zhoubiao188.llmrouter;

import java.util.EnumMap;
import java.util.Map;

/**
 * 模型价目表（USD / 1M tokens）。默认值仅用于演示“档位之间的价格倍率”，
 * 生产请替换成你们实际采购价。
 */
public final class PriceBook {

    private final EnumMap<ModelTier, double[]> prices = new EnumMap<>(ModelTier.class);

    private PriceBook() {
    }

    public static PriceBook defaultBook() {
        PriceBook book = new PriceBook();
        // 输入 / 输出，单位：USD / 1M tokens
        book.prices.put(ModelTier.LITE, new double[]{0.15, 0.60});
        book.prices.put(ModelTier.STANDARD, new double[]{0.75, 3.00});
        book.prices.put(ModelTier.PRO, new double[]{2.50, 10.00});
        return book;
    }

    public static PriceBook of(Map<ModelTier, double[]> input) {
        PriceBook book = new PriceBook();
        book.prices.putAll(input);
        return book;
    }

    public double inputPrice(ModelTier tier) {
        return price(tier)[0];
    }

    public double outputPrice(ModelTier tier) {
        return price(tier)[1];
    }

    public double costUsd(ModelTier tier, int inputTokens, int outputTokens) {
        double[] p = price(tier);
        return inputTokens / 1_000_000.0 * p[0] + outputTokens / 1_000_000.0 * p[1];
    }

    /**
     * 调用前估算：问题 token + 系统提示约 160 token，输出按 180 token 估。
     */
    public double estimateCostUsd(ModelTier tier, LlmRequest request) {
        int input = TokenEstimator.estimate(request.question()) + 160;
        int output = 180;
        return costUsd(tier, input, output);
    }

    private double[] price(ModelTier tier) {
        double[] p = prices.get(tier);
        if (p == null) {
            throw new IllegalArgumentException("no price for tier " + tier);
        }
        return p;
    }
}
