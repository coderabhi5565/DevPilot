-- Spring AI PgVectorStore table (initialize-schema is off; Flyway owns it).
-- The dimension comes from EMBEDDING_DIMENSIONS (default 768 = nomic-embed-text, measured
-- against a local Ollama). IF NOT EXISTS means an existing table with a different dimension
-- is NOT altered; VectorStoreDimensionGuard then refuses to start with explicit instructions
-- instead of failing later at insert time or mixing embedding spaces.
CREATE EXTENSION IF NOT EXISTS vector;

CREATE TABLE IF NOT EXISTS vector_store (
    id         uuid DEFAULT gen_random_uuid() PRIMARY KEY,
    content    text,
    metadata   json,
    embedding  vector(${embeddingDimensions})
);

CREATE INDEX IF NOT EXISTS spring_ai_vector_index
    ON vector_store USING hnsw (embedding vector_cosine_ops);
