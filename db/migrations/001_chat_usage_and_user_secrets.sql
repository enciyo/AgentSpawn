-- For the DB team: apply before deploying a server that reads chat usage or stores CLI tokens.
-- Without it every chat query fails (column "inputTokens" does not exist) and so does every user process
-- (the user_secrets lookup). Safe to run twice.

-- Running token and cost totals over all turns of a chat
ALTER TABLE agent
    ADD COLUMN IF NOT EXISTS "inputTokens"  BIGINT           NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS "outputTokens" BIGINT           NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS "costUsd"      DOUBLE PRECISION NOT NULL DEFAULT 0;

-- Users' CLI tokens (GH_TOKEN, CLAUDE_CODE_OAUTH_TOKEN), AES-256-GCM encrypted with SECRETS_KEY.
-- "userId" and kind are bound into the ciphertext, so a row copied to another user or kind fails to decrypt.
CREATE TABLE IF NOT EXISTS user_secrets (
    "userId"   INT         NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    kind       VARCHAR(32) NOT NULL,
    ciphertext BYTEA       NOT NULL,
    nonce      BYTEA       NOT NULL,
    PRIMARY KEY ("userId", kind)
);
