-- Epoch millis of the last successful PR open/update; drives worktree cleanup
ALTER TABLE agent
    ADD COLUMN IF NOT EXISTS "prOpenedAt" BIGINT;
