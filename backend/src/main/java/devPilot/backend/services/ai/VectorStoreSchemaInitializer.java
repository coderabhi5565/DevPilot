package devPilot.backend.services.ai;

import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;

/**
 * Adds retrieval columns and indexes to Spring AI's {@code vector_store} table.
 * Idempotent; runs after the VectorStore bean has created the table.
 */
@Component
@Slf4j
public class VectorStoreSchemaInitializer {

    static final String[] DDL = {
        // Repo id as a real column so the filter can use a btree index instead of a
        // jsonpath predicate on json metadata.
        "ALTER TABLE vector_store ADD COLUMN IF NOT EXISTS repo_id text "
                + "GENERATED ALWAYS AS (metadata->>'repoId') STORED",
        "CREATE INDEX IF NOT EXISTS vector_store_repo_id_idx ON vector_store (repo_id)",
        // Full-text index over chunk text for keyword/identifier matching. 'simple' config
        // (no stemming, no stop words) suits code. The second tsvector splits camelCase
        // (ClientIP -> Client IP) so both the whole identifier and its parts match;
        // snake_case is already split by the parser.
        "ALTER TABLE vector_store ADD COLUMN IF NOT EXISTS content_tsv tsvector "
                + "GENERATED ALWAYS AS (to_tsvector('simple', coalesce(content, '')) || "
                + "to_tsvector('simple', regexp_replace(coalesce(content, ''), '([a-z0-9])([A-Z])', '\\1 \\2', 'g'))) STORED",
        "CREATE INDEX IF NOT EXISTS vector_store_content_tsv_idx ON vector_store USING gin (content_tsv)",
    };

    private final JdbcTemplate jdbc;

    // VectorStore is injected only to order initialization after its table creation.
    public VectorStoreSchemaInitializer(JdbcTemplate jdbc, VectorStore vectorStore) {
        this.jdbc = jdbc;
    }

    @PostConstruct
    void apply() {
        for (String sql : DDL) {
            jdbc.execute(sql);
        }
        log.info("vector_store retrieval columns and indexes ensured");
    }
}
