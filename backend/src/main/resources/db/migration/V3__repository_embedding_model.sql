-- Remember which embedding model produced a repository's vectors so a provider/model
-- switch is detected (chat is refused until the repo is re-indexed) rather than silently
-- comparing vectors from different embedding spaces. NULL = indexed before this column existed.
ALTER TABLE repositories ADD COLUMN IF NOT EXISTS embedding_model varchar(200);
