package io.github.zhoubiao188.llmrouter;

import io.github.zhoubiao188.llmrouter.bench.WorkloadGenerator;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 锁定默认阈值 0.85 的行为：宁可少命中，也不能把不同意图的问题混在一起。
 */
class ThresholdTest {

    private static final double THRESHOLD = 0.85;

    @Test
    void hardNegativesStayBelowThreshold() {
        HashingEmbedder embedder = new HashingEmbedder();

        for (String[] pair : WorkloadGenerator.confusableLongTailPairs()) {
            double similarity = Vectors.cosine(embedder.embed(pair[0]), embedder.embed(pair[1]));
            assertTrue(similarity < THRESHOLD,
                    "hard negative must not hit: " + pair[0] + " / " + pair[1] + " = " + similarity);
        }

        for (String[] pair : WorkloadGenerator.confusablePairs()) {
            double similarity = Vectors.cosine(embedder.embed(pair[0]), embedder.embed(pair[1]));
            assertTrue(similarity < THRESHOLD,
                    "different intent must not hit: " + pair[0] + " / " + pair[1] + " = " + similarity);
        }
    }

    @Test
    void paraphraseRecallStaysReasonable() {
        HashingEmbedder embedder = new HashingEmbedder();
        var pairs = WorkloadGenerator.paraphrasePairs();
        long hits = pairs.stream()
                .filter(pair -> Vectors.cosine(embedder.embed(pair[0]), embedder.embed(pair[1])) >= THRESHOLD)
                .count();

        assertTrue(hits * 1.0 / pairs.size() > 0.85,
                "recall too low: " + hits + "/" + pairs.size());
        assertEquals(WorkloadGenerator.faqIntentCount(), 8);
    }
}
