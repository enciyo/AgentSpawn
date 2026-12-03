CREATE TABLE users (
    id             SERIAL PRIMARY KEY,
    "username"     VARCHAR(64)  UNIQUE NOT NULL,
    "passwordHash" VARCHAR(255) NOT NULL,
    "isAdmin"      BOOLEAN      NOT NULL DEFAULT FALSE
);

-- Only the SHA-256 hex of the bearer token is stored
CREATE TABLE user_sessions (
    "tokenHash" CHAR(64) PRIMARY KEY,
    "userId"    INT      NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    "expiresAt" BIGINT   NOT NULL
);

-- Long-lived API tokens created in the panel; only the SHA-256 hex is stored
CREATE TABLE personal_tokens (
    id          SERIAL PRIMARY KEY,
    "userId"    INT          NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    "name"      VARCHAR(64)  NOT NULL,
    "tokenHash" CHAR(64)     UNIQUE NOT NULL,
    "createdAt" BIGINT       NOT NULL
);

-- Users' CLI tokens (GH_TOKEN, CLAUDE_CODE_OAUTH_TOKEN), AES-256-GCM encrypted with SECRETS_KEY.
-- "userId" and kind are bound into the ciphertext, so a row copied to another user or kind fails to decrypt.
CREATE TABLE user_secrets (
    "userId"   INT         NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    kind       VARCHAR(32) NOT NULL,
    ciphertext BYTEA       NOT NULL,
    nonce      BYTEA       NOT NULL,
    PRIMARY KEY ("userId", kind)
);

CREATE TABLE agent (
    id           SERIAL PRIMARY KEY,
    "userId"     INT          NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    "name"       VARCHAR(50)  NOT NULL,
    "chatId"     VARCHAR(255) NOT NULL,
    "text"       VARCHAR(255) NOT NULL,
    repository   VARCHAR(255) NOT NULL,
    ref          VARCHAR(255) NOT NULL,
    "branchName" VARCHAR(255) NOT NULL,
    "prUri"      VARCHAR(255),
    provider     VARCHAR(255) NOT NULL,
    "status"     VARCHAR(50)  NOT NULL DEFAULT 'PENDING',
    "lastModel"  VARCHAR(255),
    -- The agent's ACP session id; assigned via session/new on the first run
    "sessionId"  VARCHAR(255),
    -- Epoch millis of the last successful PR open/update; drives worktree cleanup
    "prOpenedAt" BIGINT,
    -- Running token and cost totals over all turns
    "inputTokens"  BIGINT           NOT NULL DEFAULT 0,
    "outputTokens" BIGINT           NOT NULL DEFAULT 0,
    "costUsd"      DOUBLE PRECISION NOT NULL DEFAULT 0
);

-- Sessions are deleted per user; every agent query filters by owner and chat
CREATE INDEX user_sessions_user_id_idx ON user_sessions ("userId");
CREATE INDEX personal_tokens_user_id_idx ON personal_tokens ("userId");
CREATE INDEX agent_user_id_chat_id_idx ON agent ("userId", "chatId");
