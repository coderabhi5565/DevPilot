package devPilot.backend.services.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import io.lettuce.core.ClientOptions;
import io.lettuce.core.SocketOptions;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.ai.document.Document;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import tools.jackson.databind.json.JsonMapper;

class RetrievalCacheTest {

    private static final Duration EMBEDDING_TTL = Duration.ofMinutes(5);
    private static final Duration RESULT_TTL = Duration.ofMinutes(5);
    private static final JsonMapper JSON = JsonMapper.builder().build();

    static int redisPort() {
        return Integer.parseInt(System.getenv().getOrDefault("REDIS_TEST_PORT", "6380"));
    }

    static LettuceConnectionFactory startFactory(LettuceConnectionFactory factory) throws Exception {
        factory.afterPropertiesSet();
        factory.start();
        return factory;
    }

    static void stopFactory(LettuceConnectionFactory factory) throws Exception {
        if (factory != null) {
            factory.stop();
            factory.destroy();
        }
    }

    static Document doc(String id, String text, Map<String, Object> metadata) {
        return Document.builder().id(id).text(text).metadata(metadata).build();
    }

    /** Tests that need the real Redis server; skipped when it is not reachable. */
    @Nested
    class WithRedis {

        private LettuceConnectionFactory factory;
        private StringRedisTemplate template;
        private RetrievalCache cache;

        @BeforeEach
        void setUp() throws Exception {
            factory = startFactory(new LettuceConnectionFactory(new RedisStandaloneConfiguration("localhost", redisPort())));
            template = new StringRedisTemplate(factory);
            template.afterPropertiesSet();

            boolean reachable;
            try (RedisConnection connection = template.getConnectionFactory().getConnection()) {
                connection.ping();
                reachable = true;
            } catch (RuntimeException e) {
                reachable = false;
            }
            assumeTrue(reachable, "Redis not reachable on localhost:" + redisPort() + " (set REDIS_TEST_PORT)");

            cache = new RetrievalCache(template, JSON, true, EMBEDDING_TTL, RESULT_TTL);
            cache.clearAll();
        }

        @AfterEach
        void tearDown() throws Exception {
            if (cache != null) {
                cache.clearAll();
            }
            stopFactory(factory);
        }

        @Test
        void embeddingRoundTripAndWhitespaceNormalization() {
            float[] embedding = {0.1f, -2f, 3.5f};
            cache.putEmbedding("m", "q", embedding);

            assertThat(cache.getEmbedding("m", "q")).containsExactly(0.1f, -2f, 3.5f);
            assertThat(cache.getEmbedding("other-model", "q")).isNull();
            assertThat(cache.getEmbedding("m", "  q  ")).containsExactly(0.1f, -2f, 3.5f);
        }

        @Test
        void resultsRoundTrip() {
            cache.putResults("repo1", "q", List.of(
                    doc("id1", "t1", Map.of("filePath", "a.py", "startLine", 1, "endLine", 9)),
                    doc("id2", "t2", Map.of("filePath", "b.py", "startLine", 3, "endLine", 4))));

            List<Document> docs = cache.getResults("repo1", "q");

            assertThat(docs).hasSize(2);
            assertThat(docs).extracting(Document::getId).containsExactly("id1", "id2");
            assertThat(docs).extracting(Document::getText).containsExactly("t1", "t2");
            assertThat(docs.get(0).getMetadata())
                    .containsEntry("filePath", "a.py")
                    .containsEntry("startLine", 1);
            assertThat(cache.getResults("repo2", "q")).isNull();
        }

        @Test
        void evictRepoRemovesOnlyThatReposResults() {
            cache.putResults("repo1", "q", List.of(doc("id1", "t1", Map.of("filePath", "a.py"))));
            cache.putResults("repo2", "q", List.of(doc("id2", "t2", Map.of("filePath", "b.py"))));
            cache.putEmbedding("m", "q", new float[] {1f, 2f});

            long removed = cache.evictRepo("repo1");

            assertThat(removed).isGreaterThanOrEqualTo(1);
            assertThat(cache.getResults("repo1", "q")).isNull();
            assertThat(cache.getResults("repo2", "q")).hasSize(1);
            assertThat(cache.getEmbedding("m", "q")).containsExactly(1f, 2f);
        }

        @Test
        void hitAndMissCountersIncrease() {
            assertThat(cache.hits()).isZero();
            assertThat(cache.misses()).isZero();

            cache.getEmbedding("m", "q");
            assertThat(cache.misses()).isEqualTo(1);
            assertThat(cache.hits()).isZero();

            cache.putEmbedding("m", "q", new float[] {1f});
            cache.getEmbedding("m", "q");
            assertThat(cache.hits()).isEqualTo(1);
            assertThat(cache.misses()).isEqualTo(1);
        }

        @Test
        void disabledCacheNeverWritesToRedis() {
            RetrievalCache disabled = new RetrievalCache(template, JSON, false, EMBEDDING_TTL, RESULT_TTL);

            disabled.putEmbedding("m", "q", new float[] {1f});
            disabled.putResults("repo1", "q", List.of(doc("id1", "t1", Map.of())));

            assertThat(template.keys("devpilot:*")).isEmpty();
            assertThat(disabled.getEmbedding("m", "q")).isNull();
            assertThat(disabled.getResults("repo1", "q")).isNull();
        }
    }

    /** Uses a port where nothing listens, so it never needs the real Redis. */
    @Nested
    class FailOpen {

        private LettuceConnectionFactory factory;
        private RetrievalCache cache;

        @BeforeEach
        void setUp() throws Exception {
            LettuceClientConfiguration config = LettuceClientConfiguration.builder()
                    .commandTimeout(Duration.ofMillis(200))
                    .clientOptions(ClientOptions.builder()
                            .socketOptions(SocketOptions.builder().connectTimeout(Duration.ofMillis(200)).build())
                            .build())
                    .build();
            factory = startFactory(new LettuceConnectionFactory(new RedisStandaloneConfiguration("localhost", 1), config));
            cache = new RetrievalCache(new StringRedisTemplate(factory), JSON, true, EMBEDDING_TTL, RESULT_TTL);
        }

        @AfterEach
        void tearDown() throws Exception {
            stopFactory(factory);
        }

        @Test
        void redisDownIsTreatedAsMissWithoutThrowing() {
            assertThat(cache.getEmbedding("m", "q")).isNull();
            assertThat(cache.getResults("repo1", "q")).isNull();
            assertThat(cache.misses()).isEqualTo(2);
            assertThat(cache.hits()).isZero();
        }

        @Test
        void writesAndEvictionDoNotThrowWhenRedisDown() {
            cache.putEmbedding("m", "q", new float[] {1f});
            cache.putResults("repo1", "q", List.of(doc("id1", "t1", Map.of("filePath", "a.py"))));

            assertThat(cache.evictRepo("repo1")).isZero();
        }
    }

    /** enabled=false must never store and never touch Redis (checked against an unreachable Redis). */
    @Nested
    class Disabled {

        private LettuceConnectionFactory factory;
        private RetrievalCache cache;

        @BeforeEach
        void setUp() throws Exception {
            factory = startFactory(new LettuceConnectionFactory(new RedisStandaloneConfiguration("localhost", 1)));
            cache = new RetrievalCache(new StringRedisTemplate(factory), JSON, false, EMBEDDING_TTL, RESULT_TTL);
        }

        @AfterEach
        void tearDown() throws Exception {
            stopFactory(factory);
        }

        @Test
        void neverStoresAndNeverTouchesRedis() {
            cache.putEmbedding("m", "q", new float[] {1f});
            cache.putResults("repo1", "q", List.of(doc("id1", "t1", Map.of())));

            assertThat(cache.getEmbedding("m", "q")).isNull();
            assertThat(cache.getResults("repo1", "q")).isNull();
            assertThat(cache.evictRepo("repo1")).isZero();
            cache.clearAll();
            assertThat(cache.hits()).isZero();
            assertThat(cache.misses()).isZero();
        }
    }
}
