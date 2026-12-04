package io.github.zhoubiao188.llmrouter;

/**
 * 缓存计数器。用于测试与监控。
 */
public final class CacheStats {

    private long exactHits;
    private long semanticHits;
    private long misses;
    private long stores;
    private long evictions;
    private long expirations;

    synchronized void exactHit() {
        exactHits++;
    }

    synchronized void semanticHit() {
        semanticHits++;
    }

    synchronized void miss() {
        misses++;
    }

    synchronized void store() {
        stores++;
    }

    synchronized void evict() {
        evictions++;
    }

    synchronized void expire() {
        expirations++;
    }

    public synchronized Snapshot snapshot() {
        return new Snapshot(exactHits, semanticHits, misses, stores, evictions, expirations);
    }

    public record Snapshot(
            long exactHits,
            long semanticHits,
            long misses,
            long stores,
            long evictions,
            long expirations) {

        public long hits() {
            return exactHits + semanticHits;
        }

        public long lookups() {
            return hits() + misses;
        }

        public double hitRate() {
            return lookups() == 0 ? 0.0 : (double) hits() / lookups();
        }
    }
}
