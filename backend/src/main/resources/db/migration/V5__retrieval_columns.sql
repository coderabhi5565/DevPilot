-- Retrieval columns and indexes on vector_store (moved from VectorStoreSchemaInitializer so
-- Flyway owns the whole schema).
-- repo_id as a real, btree-indexed column so repo filtering does not go through a jsonpath
-- predicate on json metadata.
ALTER TABLE vector_store ADD COLUMN IF NOT EXISTS repo_id text
    GENERATED ALWAYS AS (metadata->>'repoId') STORED;
CREATE INDEX IF NOT EXISTS vector_store_repo_id_idx ON vector_store (repo_id);

-- Full-text index over chunk text for keyword/identifier matching. 'simple' config (no stemming,
-- no stop words) suits code. The second tsvector splits camelCase (ClientIP -> Client IP) so both
-- the whole identifier and its parts match; snake_case is already split by the parser.
ALTER TABLE vector_store ADD COLUMN IF NOT EXISTS content_tsv tsvector
    GENERATED ALWAYS AS (
        to_tsvector('simple', coalesce(content, '')) ||
        to_tsvector('simple', regexp_replace(coalesce(content, ''), '([a-z0-9])([A-Z])', '\1 \2', 'g'))
    ) STORED;
CREATE INDEX IF NOT EXISTS vector_store_content_tsv_idx ON vector_store USING gin (content_tsv);
