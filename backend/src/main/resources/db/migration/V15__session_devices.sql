-- The session list: which browser and address each sign-in came from (the latest refresh's values). Nullable columns,
-- no rewrite; sessions opened before this show as an unknown device.
ALTER TABLE refresh_tokens ADD COLUMN user_agent text CHECK (length(user_agent) <= 300);
ALTER TABLE refresh_tokens ADD COLUMN ip_address text CHECK (length(ip_address) <= 64);
CREATE INDEX refresh_tokens_active ON refresh_tokens (user_id) WHERE revoked_at IS NULL;   -- the session list
