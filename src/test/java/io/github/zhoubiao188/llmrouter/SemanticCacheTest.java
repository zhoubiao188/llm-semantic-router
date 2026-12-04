package io.github.zhoubiao188.llmrouter;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SemanticCacheTest {

    private static final String VERSION = "faq-v1";
    private static final String TASK = "FAQ:json";
    private static final String NS = "tenant-a";

    @Test
    void exactMatchHitsWithoutEmbeddingWork() {
        SemanticCache cache = cache(100, Duration.ofHours(1), 0.85);
        cache.put(NS, VERSION, TASK, "如何申请退款", response("answer-1"));

        var hit = cache.get(NS, VERSION, TASK, "请问如何申请退款？", ModelTier.LITE);

        assertTrue(hit.isPresent());
        assertTrue(hit.get().exact());
        assertEquals("answer-1", hit.get().response().text());
        assertTrue(hit.get().response().fromCache());
    }

    @Test
    void paraphraseHitsSemanticPath() {
        SemanticCache cache = cache(100, Duration.ofHours(1), 0.80);
        cache.put(NS, VERSION, TASK, "如何申请退款", response("answer-1"));

        var hit = cache.get(NS, VERSION, TASK, "退款怎么申请", ModelTier.LITE);

        assertTrue(hit.isPresent());
        assertFalse(hit.get().exact());
        assertTrue(hit.get().similarity() > 0.99);
    }

    @Test
    void belowThresholdMisses() {
        SemanticCache cache = cache(100, Duration.ofHours(1), 0.99);
        cache.put(NS, VERSION, TASK, "如何申请退款", response("answer-1"));

        assertTrue(cache.get(NS, VERSION, TASK, "如何申请退货", ModelTier.LITE).isEmpty());
    }

    @Test
    void tenantsAreIsolated() {
        SemanticCache cache = cache(100, Duration.ofHours(1), 0.80);
        cache.put("tenant-a", VERSION, TASK, "如何申请退款", response("a"));

        assertTrue(cache.get("tenant-b", VERSION, TASK, "如何申请退款", ModelTier.LITE).isEmpty());
    }

    @Test
    void promptVersionsAreIsolated() {
        SemanticCache cache = cache(100, Duration.ofHours(1), 0.80);
        cache.put(NS, "v1", TASK, "如何申请退款", response("a"));

        assertTrue(cache.get(NS, "v2", TASK, "如何申请退款", ModelTier.LITE).isEmpty());
    }

    @Test
    void taskTypesAreIsolated() {
        SemanticCache cache = cache(100, Duration.ofHours(1), 0.80);
        cache.put(NS, VERSION, "FAQ:json", "如何申请退款", response("a"));

        assertTrue(cache.get(NS, VERSION, "FAQ:text", "如何申请退款", ModelTier.LITE).isEmpty());
    }

    @Test
    void cachedTierMustMeetMinimum() {
        SemanticCache cache = cache(100, Duration.ofHours(1), 0.80);
        cache.put(NS, VERSION, TASK, "如何申请退款", response("a", ModelTier.LITE));

        assertTrue(cache.get(NS, VERSION, TASK, "如何申请退款", ModelTier.STANDARD).isEmpty());
        assertTrue(cache.get(NS, VERSION, TASK, "如何申请退款", ModelTier.LITE).isPresent());
    }

    @Test
    void expiredEntriesAreEvictedLazily() {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-04T00:00:00Z"));
        SemanticCache cache = new SemanticCache(100, Duration.ofHours(1), 0.80, clock, new HashingEmbedder());
        cache.put(NS, VERSION, TASK, "如何申请退款", response("a"));

        clock.advance(Duration.ofHours(2));

        assertTrue(cache.get(NS, VERSION, TASK, "如何申请退款", ModelTier.LITE).isEmpty());
        assertEquals(1, cache.stats().expirations());
    }

    @Test
    void lruEvictsEldestEntry() {
        SemanticCache cache = cache(2, Duration.ofHours(1), 0.85);
        cache.put(NS, VERSION, TASK, "如何申请退款", response("1"));
        cache.put(NS, VERSION, TASK, "如何开发票", response("2"));
        cache.put(NS, VERSION, TASK, "如何查询物流", response("3"));

        assertTrue(cache.get(NS, VERSION, TASK, "如何申请退款", ModelTier.LITE).isEmpty());
        assertTrue(cache.get(NS, VERSION, TASK, "如何开发票", ModelTier.LITE).isPresent());
        assertEquals(1, cache.stats().evictions());
    }

    @Test
    void statsCountHitsAndMisses() {
        SemanticCache cache = cache(100, Duration.ofHours(1), 0.80);
        cache.put(NS, VERSION, TASK, "如何申请退款", response("a"));
        cache.get(NS, VERSION, TASK, "如何申请退款", ModelTier.LITE);
        cache.get(NS, VERSION, TASK, "退款怎么申请", ModelTier.LITE);
        cache.get(NS, VERSION, TASK, "如何开发票", ModelTier.LITE);

        CacheStats.Snapshot stats = cache.stats();
        assertEquals(2, stats.hits());
        assertEquals(1, stats.misses());
        assertEquals(2.0 / 3.0, stats.hitRate(), 1e-9);
    }

    @Test
    void disabledCacheNeverHits() {
        SemanticCache cache = SemanticCache.disabled();
        cache.put(NS, VERSION, TASK, "如何申请退款", response("a"));

        assertTrue(cache.get(NS, VERSION, TASK, "如何申请退款", ModelTier.LITE).isEmpty());
    }

    private static SemanticCache cache(int max, Duration ttl, double threshold) {
        return new SemanticCache(max, ttl, threshold, Clock.fixed(Instant.parse("2026-12-04T00:00:00Z"), ZoneOffset.UTC),
                new HashingEmbedder());
    }

    private static LlmResponse response(String text) {
        return response(text, ModelTier.STANDARD);
    }

    private static LlmResponse response(String text, ModelTier tier) {
        return new LlmResponse(text, "model-" + tier, tier, 20, 10, 100, false);
    }

    private static final class MutableClock extends Clock {
        private Instant instant;

        MutableClock(Instant instant) {
            this.instant = instant;
        }

        void advance(Duration duration) {
            instant = instant.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }
}
