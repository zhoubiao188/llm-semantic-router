package io.github.zhoubiao188.llmrouter;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 两级语义缓存：
 * <ol>
 *   <li>精确匹配：归一化问题 + 租户 + prompt 版本 + 任务类型；</li>
 *   <li>语义匹配：同一租户下做余弦相似度检索，超过阈值即命中。</li>
 * </ol>
 *
 * 具备 TTL、按租户容量上限（LRU）、prompt 版本隔离与档位约束。
 * 生产环境可将语义索引替换为 Redis + pgvector / Milvus，接口保持不变。
 */
public final class SemanticCache {

    /** 命中结果。similarity = 1.0 表示精确命中。 */
    public record Hit(LlmResponse response, double similarity, boolean exact) {
    }

    private static final class Entry {
        final String exactKey;
        final String namespace;
        final String promptVersion;
        final String taskKey;
        final String normalizedQuery;
        final float[] vector;
        final LlmResponse response;
        final long createdAt;
        long lastAccess;

        Entry(String exactKey, String namespace, String promptVersion, String taskKey,
              String normalizedQuery, float[] vector, LlmResponse response, long createdAt) {
            this.exactKey = exactKey;
            this.namespace = namespace;
            this.promptVersion = promptVersion;
            this.taskKey = taskKey;
            this.normalizedQuery = normalizedQuery;
            this.vector = vector;
            this.response = response;
            this.createdAt = createdAt;
            this.lastAccess = createdAt;
        }
    }

    private final int maxEntriesPerNamespace;
    private final long ttlMillis;
    private final double similarityThreshold;
    private final Clock clock;
    private final Embedder embedder;
    private final CacheStats stats = new CacheStats();

    private final Map<String, Entry> exactIndex = new HashMap<>();
    private final Map<String, LinkedHashMap<String, Entry>> semanticIndex = new HashMap<>();

    public SemanticCache(int maxEntriesPerNamespace,
                         Duration ttl,
                         double similarityThreshold,
                         Clock clock,
                         Embedder embedder) {
        if (maxEntriesPerNamespace < 0) {
            throw new IllegalArgumentException("maxEntriesPerNamespace must be >= 0");
        }
        if (similarityThreshold < 0 || similarityThreshold > 1) {
            throw new IllegalArgumentException("similarityThreshold must be in [0,1]");
        }
        this.maxEntriesPerNamespace = maxEntriesPerNamespace;
        this.ttlMillis = ttl.toMillis();
        this.similarityThreshold = similarityThreshold;
        this.clock = clock;
        this.embedder = embedder;
    }

    public static SemanticCache defaults() {
        return new SemanticCache(5000, Duration.ofHours(24), 0.85, Clock.systemUTC(), new HashingEmbedder());
    }

    /** 关闭缓存（用于基准对照）。 */
    public static SemanticCache disabled() {
        return new SemanticCache(0, Duration.ofMillis(1), 0.99, Clock.systemUTC(), new HashingEmbedder());
    }

    public synchronized Optional<Hit> get(String namespace,
                                          String promptVersion,
                                          String taskKey,
                                          String query,
                                          ModelTier minTier) {
        if (maxEntriesPerNamespace == 0) {
            stats.miss();
            return Optional.empty();
        }

        long now = clock.millis();
        String normalized = embedder.normalize(query);
        String exactKey = exactKey(namespace, promptVersion, taskKey, normalized);

        Entry exact = exactIndex.get(exactKey);
        if (exact != null) {
            if (expired(exact, now)) {
                remove(exact);
                stats.expire();
            } else if (exact.response.tier().atLeast(minTier)) {
                touch(exact, now);
                stats.exactHit();
                return Optional.of(new Hit(exact.response.asCached(), 1.0, true));
            }
        }

        LinkedHashMap<String, Entry> bucket = semanticIndex.get(namespace);
        if (bucket == null) {
            stats.miss();
            return Optional.empty();
        }

        float[] queryVector = embedder.embed(query);
        Entry best = null;
        double bestSimilarity = -1.0;
        List<String> expiredKeys = new ArrayList<>();

        for (Map.Entry<String, Entry> e : bucket.entrySet()) {
            Entry entry = e.getValue();
            if (expired(entry, now)) {
                expiredKeys.add(e.getKey());
                continue;
            }
            if (!entry.promptVersion.equals(promptVersion) || !entry.taskKey.equals(taskKey)) {
                continue;
            }
            if (!entry.response.tier().atLeast(minTier)) {
                continue;
            }
            double similarity = Vectors.cosine(queryVector, entry.vector);
            if (similarity > bestSimilarity) {
                bestSimilarity = similarity;
                best = entry;
            }
        }

        for (String key : expiredKeys) {
            Entry removed = bucket.remove(key);
            if (removed != null) {
                exactIndex.remove(removed.exactKey);
            }
            stats.expire();
        }

        if (best != null && bestSimilarity >= similarityThreshold) {
            touch(best, now);
            stats.semanticHit();
            return Optional.of(new Hit(best.response.asCached(), bestSimilarity, false));
        }

        stats.miss();
        return Optional.empty();
    }

    public synchronized void put(String namespace,
                                 String promptVersion,
                                 String taskKey,
                                 String query,
                                 LlmResponse response) {
        if (maxEntriesPerNamespace == 0) {
            return;
        }

        String normalized = embedder.normalize(query);
        String exactKey = exactKey(namespace, promptVersion, taskKey, normalized);

        Entry old = exactIndex.remove(exactKey);
        if (old != null) {
            LinkedHashMap<String, Entry> oldBucket = semanticIndex.get(namespace);
            if (oldBucket != null) {
                oldBucket.remove(exactKey);
            }
        }

        Entry entry = new Entry(
                exactKey,
                namespace,
                promptVersion,
                taskKey,
                normalized,
                embedder.embed(query),
                response,
                clock.millis());

        exactIndex.put(exactKey, entry);
        LinkedHashMap<String, Entry> bucket =
                semanticIndex.computeIfAbsent(namespace, k -> new LinkedHashMap<>(16, 0.75f, true));
        bucket.put(exactKey, entry);
        stats.store();

        while (bucket.size() > maxEntriesPerNamespace) {
            Iterator<Map.Entry<String, Entry>> it = bucket.entrySet().iterator();
            Map.Entry<String, Entry> eldest = it.next();
            it.remove();
            exactIndex.remove(eldest.getValue().exactKey);
            stats.evict();
        }
    }

    public CacheStats.Snapshot stats() {
        return stats.snapshot();
    }

    public synchronized void clear() {
        exactIndex.clear();
        semanticIndex.clear();
    }

    public double similarityThreshold() {
        return similarityThreshold;
    }

    private void touch(Entry entry, long now) {
        entry.lastAccess = now;
        LinkedHashMap<String, Entry> bucket = semanticIndex.get(entry.namespace);
        if (bucket != null) {
            bucket.get(entry.exactKey);
        }
    }

    private void remove(Entry entry) {
        exactIndex.remove(entry.exactKey);
        LinkedHashMap<String, Entry> bucket = semanticIndex.get(entry.namespace);
        if (bucket != null) {
            bucket.remove(entry.exactKey);
        }
    }

    private boolean expired(Entry entry, long now) {
        return now - entry.createdAt > ttlMillis;
    }

    private static String exactKey(String namespace, String promptVersion, String taskKey, String normalized) {
        return namespace + '\u0000' + promptVersion + '\u0000' + taskKey + '\u0000' + normalized;
    }
}
