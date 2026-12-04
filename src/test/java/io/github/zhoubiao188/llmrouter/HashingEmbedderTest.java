package io.github.zhoubiao188.llmrouter;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HashingEmbedderTest {

    private final HashingEmbedder embedder = new HashingEmbedder();

    @Test
    void normalizesPolitenessAndSynonyms() {
        assertEquals("退款如何申请", embedder.normalize("请问退款怎么申请呢？"));
        assertEquals("如何发票", embedder.normalize("怎么开发票，谢谢"));
        assertEquals("物流如何查询", embedder.normalize("请问快递怎么查？"));
        assertEquals("支付失败如何处理", embedder.normalize("扣款失败怎么办"));
    }

    @Test
    void tokenizesDomainPhrasesAsWholeTokens() {
        assertEquals(List.of("退款", "撤销方式", "是", "什么"),
                HashingEmbedder.tokenize(embedder.normalize("退款撤销方式是什么？")));
        assertEquals(List.of("发票", "操作流程", "是", "什么"),
                HashingEmbedder.tokenize(embedder.normalize("发票操作流程是什么？")));
    }

    @Test
    void paraphrasesAreNearlyIdentical() {
        float[] a = embedder.embed("如何申请退款");
        float[] b = embedder.embed("退款怎么申请");
        assertTrue(Vectors.cosine(a, b) > 0.99, "same content words should be close");
    }

    @Test
    void differentIntentsStayApart() {
        double similarity = Vectors.cosine(
                embedder.embed("如何申请退款"),
                embedder.embed("如何申请退货"));
        assertTrue(similarity < 0.80, "similar wording but different intent must not hit");
    }

    @Test
    void differentAspectsStayApart() {
        double similarity = Vectors.cosine(
                embedder.embed("退款到账时间是什么"),
                embedder.embed("退款审核时间是什么"));
        assertTrue(similarity < 0.85);
    }

    @Test
    void embeddingIsDeterministicAndNormalized() {
        float[] a = embedder.embed("如何申请退款");
        float[] b = embedder.embed("如何申请退款");
        assertEquals(a.length, b.length);
        for (int i = 0; i < a.length; i++) {
            assertEquals(a[i], b[i], 0.0f);
        }
        assertEquals(1.0, Math.sqrt(Vectors.cosine(a, a)), 1e-9);
    }

    @Test
    void emptyTextProducesZeroVector() {
        float[] v = embedder.embed("   ");
        for (float x : v) {
            assertEquals(0.0f, x);
        }
    }
}
