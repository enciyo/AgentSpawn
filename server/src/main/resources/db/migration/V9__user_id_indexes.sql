-- Sessions are deleted per user, and every agent query filters by owner
CREATE INDEX IF NOT EXISTS user_sessions_user_id_idx ON user_sessions ("userId");
CREATE INDEX IF NOT EXISTS agent_user_id_idx ON agent ("userId");
