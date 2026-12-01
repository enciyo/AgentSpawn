CREATE TABLE IF NOT EXISTS users (
    id           SERIAL PRIMARY KEY,
    "username"     VARCHAR(64)  UNIQUE NOT NULL,
    "passwordHash" VARCHAR(255) NOT NULL,
    "isAdmin"      BOOLEAN      NOT NULL DEFAULT FALSE
);

-- Only the SHA-256 hex of the bearer token is stored
CREATE TABLE IF NOT EXISTS user_sessions (
    "tokenHash" CHAR(64) PRIMARY KEY,
    "userId"    INT      NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    "expiresAt" BIGINT   NOT NULL
);

-- Nullable until existing agents are assigned to the admin user
ALTER TABLE agent
    ADD COLUMN IF NOT EXISTS "userId" INT REFERENCES users(id) ON DELETE CASCADE;
