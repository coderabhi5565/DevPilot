package devPilot.backend.services.ai;

import java.util.List;
import java.util.Map;

import org.springframework.ai.document.Document;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Direct SQL over Spring AI's {@code vector_store} table, scoped to one repository through
 * the generated, btree-indexed {@code repo_id} column (see {@link VectorStoreSchemaInitializer}).
 *
 * <p>Why not {@code VectorStore.similaritySearch}: it applies the repo filter as a jsonpath
 * predicate on the {@code json} metadata after the HNSW scan, so with many repos in one table
 * the scan's ~40 candidates ({@code hnsw.ef_search}) may contain few or none from the target
 * repo. Here the filter is a plain indexed column and HNSW iterative scans (pgvector 0.8)
 * keep scanning until {@code limit} matching rows are found.
 */
@Component
public class ChunkSearchRepository {

    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {};

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final JsonMapper jsonMapper;

    public ChunkSearchRepository(JdbcTemplate jdbc, TransactionTemplate tx, JsonMapper jsonMapper) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.jsonMapper = jsonMapper;
    }

    /** Nearest chunks of one repo by cosine distance, best first. */
    public List<Document> vectorSearch(String repoId, float[] queryEmbedding, int limit) {
        String vector = toVectorLiteral(queryEmbedding);
        return tx.execute(status -> {
            // SET LOCAL only lasts for this transaction, so pooled connections are unaffected.
            jdbc.execute("SET LOCAL hnsw.iterative_scan = strict_order");
            jdbc.execute("SET LOCAL hnsw.ef_search = " + Math.max(40, limit * 2));
            return jdbc.query("""
                    SELECT id::text, content, metadata::text
                    FROM vector_store
                    WHERE repo_id = ?
                    ORDER BY embedding <=> ?::vector
                    LIMIT ?
                    """, documentMapper(), repoId, vector, limit);
        });
    }

    /**
     * Full-text search within one repo, best first by ts_rank_cd.
     *
     * @param tsQuery an OR-ed to_tsquery('simple', ...) string from {@link KeywordQuery}
     */
    public List<Document> keywordSearch(String repoId, String tsQuery, int limit) {
        if (tsQuery == null || tsQuery.isBlank()) {
            return List.of();
        }
        return jdbc.query("""
                SELECT id::text, content, metadata::text
                FROM vector_store, to_tsquery('simple', ?) AS q
                WHERE repo_id = ? AND content_tsv @@ q
                ORDER BY ts_rank_cd(content_tsv, q) DESC, id
                LIMIT ?
                """, documentMapper(), tsQuery, repoId, limit);
    }

    static String toVectorLiteral(float[] v) {
        StringBuilder sb = new StringBuilder(v.length * 10).append('[');
        for (int i = 0; i < v.length; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(v[i]);
        }
        return sb.append(']').toString();
    }

    private RowMapper<Document> documentMapper() {
        return (rs, rowNum) -> Document.builder()
                .id(rs.getString(1))
                .text(rs.getString(2))
                .metadata(parse(rs.getString(3)))
                .build();
    }

    private Map<String, Object> parse(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        return jsonMapper.readValue(json, MAP);
    }
}
