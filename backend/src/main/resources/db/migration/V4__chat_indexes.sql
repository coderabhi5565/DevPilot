-- Lookups used by ChatSessionRepository / ChatMessageRepository had no index.
CREATE INDEX IF NOT EXISTS idx_chat_messages_session_created ON chat_messages (session_id, created_at);
CREATE INDEX IF NOT EXISTS idx_chat_sessions_user_repo_created ON chat_sessions (user_id, repository_id, created_at DESC);
