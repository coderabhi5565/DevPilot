package devPilot.backend.services.ai;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import org.springframework.ai.document.Document;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import lombok.extern.slf4j.Slf4j;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Redis cache for the two expensive steps of a retrieval:
 * <ul>
 *   <li>query embeddings: {@code devpilot:emb:<model>:<sha256(question)>}, long TTL, repo-independent;</li>
 *   <li>retrieval results: {@code devpilot:ret:<repoId>:<sha256(question)>}, short TTL, evicted with
 *       SCAN + UNLINK whenever that repo is re-indexed so answers never come from a stale index.</li>
 * </ul>
 * Fails open: any Redis error is logged and treated as a cache miss, so chat keeps working
 * (just slower) when Redis is down.
 */
@Component
@Slf4j
public class RetrievalCache {

    private static final String PREFIX = "devpilot:";
    private static final TypeReference<List<Map<String, Object>>> HITS = new TypeReference<>() {};

    private final StringRedisTemplate redis;
    private final JsonMapper jsonMapper;
    private final boolean enabled;
    private final Duration embeddingTtl;
    private final Duration resultTtl;

    private final AtomicLong hits = new AtomicLong();
    private final AtomicLong misses = new AtomicLong();

    public RetrievalCache(
            StringRedisTemplate redis,
            JsonMapper jsonMapper,
            @Value("${app.cache.enabled:true}") boolean enabled,
            @Value("${app.cache.embedding-ttl:7d}") Duration embeddingTtl,
            @Value("${app.cache.result-ttl:1h}") Duration resultTtl) {
        this.redis = redis;
        this.jsonMapper = jsonMapper;
        this.enabled = enabled;
        this.embeddingTtl = embeddingTtl;
        this.resultTtl = resultTtl;
    }

    public float[] getEmbedding(String model, String question) {
        String value = get(embeddingKey(model, question));
        return value == null ? null : decode(value);
    }

    public void putEmbedding(String model, String question, float[] embedding) {
        put(embeddingKey(model, question), encode(embedding), embeddingTtl);
    }

    public List<Document> getResults(String repoId, String question) {
        String value = get(resultKey(repoId, question));
        if (value == null) {
            return null;
        }
        try {
            List<Document> docs = new ArrayList<>();
            for (Map<String, Object> m : jsonMapper.readValue(value, HITS)) {
                @SuppressWarnings("unchecked")
                Map<String, Object> metadata = (Map<String, Object>) m.get("metadata");
                docs.add(Document.builder()
                        .id((String) m.get("id"))
                        .text((String) m.get("text"))
                        .metadata(metadata)
                        .build());
            }
            return docs;
        } catch (RuntimeException e) {
            log.warn("Discarding unreadable cached retrieval result: {}", e.getMessage());
            return null;
        }
    }

    public void putResults(String repoId, String question, List<Document> docs) {
        List<Map<String, Object>> payload = docs.stream()
                .map(d -> Map.<String, Object>of("id", d.getId(), "text", d.getText(), "metadata", d.getMetadata()))
                .toList();
        put(resultKey(repoId, question), jsonMapper.writeValueAsString(payload), resultTtl);
    }

    /** Deletes every cached retrieval result of one repository. Returns the number of keys removed. */
    public long evictRepo(String repoId) {
        if (!enabled) {
            return 0;
        }
        try {
            List<String> keys = new ArrayList<>();
            ScanOptions options = ScanOptions.scanOptions().match(PREFIX + "ret:" + repoId + ":*").count(500).build();
            try (Cursor<String> cursor = redis.scan(options)) {
                cursor.forEachRemaining(keys::add);
            }
            if (keys.isEmpty()) {
                return 0;
            }
            Long removed = redis.unlink(keys);
            return removed == null ? 0 : removed;
        } catch (RuntimeException e) {
            log.warn("Redis evict failed for repo {}: {}", repoId, e.getMessage());
            return 0;
        }
    }

    /** Removes all DevPilot keys (benchmarks use this to measure a cold cache). */
    public void clearAll() {
        if (!enabled) {
            return;
        }
        List<String> keys = new ArrayList<>();
        try (Cursor<String> cursor = redis.scan(ScanOptions.scanOptions().match(PREFIX + "*").count(1000).build())) {
            cursor.forEachRemaining(keys::add);
        }
        if (!keys.isEmpty()) {
            redis.unlink(keys);
        }
    }

    public long hits() {
        return hits.get();
    }

    public long misses() {
        return misses.get();
    }

    private String get(String key) {
        if (!enabled) {
            return null;
        }
        try {
            String value = redis.opsForValue().get(key);
            (value == null ? misses : hits).incrementAndGet();
            return value;
        } catch (RuntimeException e) {
            misses.incrementAndGet();
            log.debug("Redis get failed ({}), treating as miss", e.getMessage());
            return null;
        }
    }

    private void put(String key, String value, Duration ttl) {
        if (!enabled) {
            return;
        }
        try {
            redis.opsForValue().set(key, value, ttl);
        } catch (RuntimeException e) {
            log.debug("Redis set failed ({}), skipping cache write", e.getMessage());
        }
    }

    static String embeddingKey(String model, String question) {
        return PREFIX + "emb:" + model + ":" + sha256(normalize(question));
    }

    static String resultKey(String repoId, String question) {
        return PREFIX + "ret:" + repoId + ":" + sha256(normalize(question));
    }

    static String normalize(String question) {
        return question == null ? "" : question.strip().replaceAll("\\s+", " ");
    }

    static String encode(float[] v) {
        ByteBuffer buf = ByteBuffer.allocate(v.length * Float.BYTES);
        for (float f : v) {
            buf.putFloat(f);
        }
        return Base64.getEncoder().encodeToString(buf.array());
    }

    static float[] decode(String s) {
        ByteBuffer buf = ByteBuffer.wrap(Base64.getDecoder().decode(s));
        float[] v = new float[buf.remaining() / Float.BYTES];
        for (int i = 0; i < v.length; i++) {
            v[i] = buf.getFloat();
        }
        return v;
    }

    private static String sha256(String s) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
