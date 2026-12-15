package devPilot.backend.config;

import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Fails fast when the existing {@code vector_store.embedding} column has a different dimension
 * than the configured embedding model, instead of failing at the first insert or (worse)
 * leaving vectors from two different embedding models in one table.
 *
 * <p>It never alters or deletes data. The operator decides, using the message below.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class VectorStoreDimensionGuard implements ApplicationRunner {

    private final JdbcTemplate jdbcTemplate;

    @Value("${app.embedding.dimensions}")
    private int configuredDimensions;

    @Value("${app.embedding.model-id}")
    private String modelId;

    @Override
    public void run(ApplicationArguments args) {
        // pgvector stores the dimension in pg_attribute.atttypmod for vector(n) columns.
        List<Integer> found = jdbcTemplate.queryForList(
                """
                SELECT a.atttypmod FROM pg_attribute a
                WHERE a.attrelid = to_regclass('public.vector_store') AND a.attname = 'embedding'
                """,
                Integer.class);
        if (found.isEmpty()) {
            throw new IllegalStateException("public.vector_store is missing; Flyway migration V2 did not run.");
        }
        int actual = found.get(0);
        if (actual != configuredDimensions) {
            throw new IllegalStateException("""

                    Embedding dimension mismatch: vector_store.embedding is vector(%d) but the configured
                    embedding model (%s) is set to %d dimensions (EMBEDDING_DIMENSIONS).
                    Existing vectors were produced by a different model and cannot be searched with this one.
                    Nothing was changed. To switch models deliberately:
                      1. DROP TABLE vector_store;   (this deletes all indexed code vectors)
                      2. UPDATE repositories SET index_status = 'PENDING', embedding_model = NULL;
                      3. restart the backend (Flyway recreates vector_store at %d dimensions) and re-index repos.
                    Or set EMBEDDING_DIMENSIONS=%d to keep using the old model.
                    """.formatted(actual, modelId, configuredDimensions, configuredDimensions, actual));
        }
        log.info("vector_store dimension OK: {} ({})", actual, modelId);
    }
}
