-- Make file paths keyword-searchable: besides the plain and camelCase-split tsvectors, split
-- path separators and punctuation (lib/router/layer.js -> lib router layer js) so the
-- "// File: <path>" header in each chunk matches by its components; the parser alone emits a
-- whole path as one token. New column name because a generated column's expression cannot be
-- changed in place; the old content_tsv (and its index) is dropped.
ALTER TABLE vector_store ADD COLUMN IF NOT EXISTS search_tsv tsvector
    GENERATED ALWAYS AS (
        to_tsvector('simple', coalesce(content, '')) ||
        to_tsvector('simple', regexp_replace(coalesce(content, ''), '([a-z0-9])([A-Z])', '\1 \2', 'g')) ||
        to_tsvector('simple', regexp_replace(coalesce(content, ''), '[/._-]', ' ', 'g'))
    ) STORED;
CREATE INDEX IF NOT EXISTS vector_store_search_tsv_idx ON vector_store USING gin (search_tsv);

DROP INDEX IF EXISTS vector_store_content_tsv_idx;
ALTER TABLE vector_store DROP COLUMN IF EXISTS content_tsv;
