-- The relay's D1 database. Apply with:
--   npx wrangler d1 execute tender-relay --remote --file=schema.sql

CREATE TABLE IF NOT EXISTS subscriptions (
  id          TEXT PRIMARY KEY,
  platform    TEXT NOT NULL,     -- apns or fcm
  environment TEXT,              -- sandbox or production (apns only)
  token       TEXT NOT NULL,     -- the device token
  vapid       TEXT NOT NULL,     -- the Frigate server's VAPID public key
  secret      TEXT NOT NULL,     -- SHA-256 (base64url) of the secret the app holds
  created     TEXT NOT NULL
);

-- Tokens shared by all of the Worker's instances (the APNs JWT, Google's access token).
CREATE TABLE IF NOT EXISTS state (
  key   TEXT PRIMARY KEY,
  value TEXT NOT NULL,
  until INTEGER NOT NULL         -- milliseconds since 1970
);
