package io.github.zhoubiao188.llmrouter;

/**
 * 零依赖 token 估算：中文按字计，英文按 4 字符约 1 token。
 * 只用于成本预估，生产可替换为模型官方 tokenizer。
 */
public final class TokenEstimator {

    private TokenEstimator() {
    }

    public static int estimate(String text) {
        if (text == null || text.isBlank()) {
            return 0;
        }
        int tokens = 0;
        int latinRun = 0;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            if (isHan(cp)) {
                if (latinRun > 0) {
                    tokens += (latinRun + 3) / 4;
                    latinRun = 0;
                }
                tokens++;
            } else if (Character.isLetterOrDigit(cp)) {
                latinRun++;
            } else if (latinRun > 0) {
                tokens += (latinRun + 3) / 4;
                latinRun = 0;
            }
            i += Character.charCount(cp);
        }
        if (latinRun > 0) {
            tokens += (latinRun + 3) / 4;
        }
        return Math.max(1, tokens);
    }

    private static boolean isHan(int cp) {
        return Character.UnicodeScript.of(cp) == Character.UnicodeScript.HAN;
    }
}
