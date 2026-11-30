CREATE TABLE users (
  id TEXT PRIMARY KEY,
  expires_ms INTEGER NOT NULL DEFAULT 0,
  total_ads INTEGER NOT NULL DEFAULT 0,
  last_grant_ms INTEGER NOT NULL DEFAULT 0,
  created_ms INTEGER NOT NULL,
  integrity_ms INTEGER NOT NULL DEFAULT 0,
  device_ok INTEGER NOT NULL DEFAULT 0
);
CREATE TABLE intents (
  id TEXT PRIMARY KEY,
  user_id TEXT NOT NULL REFERENCES users(id),
  ad_unit TEXT NOT NULL,
  created_ms INTEGER NOT NULL,
  show_until_ms INTEGER NOT NULL,
  accept_until_ms INTEGER NOT NULL,
  day INTEGER NOT NULL,
  state TEXT NOT NULL DEFAULT 'pending' CHECK(state IN ('pending','granted','cancelled')),
  device_ok INTEGER NOT NULL,
  grant_ms INTEGER
);
CREATE INDEX intents_user_day ON intents(user_id, day, state);
CREATE INDEX intents_pending ON intents(user_id, state, accept_until_ms);
CREATE INDEX intents_expiry ON intents(accept_until_ms);
CREATE TABLE transactions (
  transaction_id TEXT PRIMARY KEY,
  intent_id TEXT NOT NULL UNIQUE REFERENCES intents(id),
  user_id TEXT NOT NULL REFERENCES users(id),
  event_ms INTEGER NOT NULL,
  received_ms INTEGER NOT NULL
);
CREATE INDEX transactions_time ON transactions(received_ms);
CREATE TRIGGER reserve_intent BEFORE INSERT ON intents
BEGIN
  SELECT CASE WHEN EXISTS (
    SELECT 1 FROM intents WHERE user_id=NEW.user_id AND state='pending' AND accept_until_ms>=NEW.created_ms
  ) THEN RAISE(ABORT, 'PENDING_REWARD') END;
  SELECT CASE WHEN (
    SELECT COUNT(*) FROM intents WHERE user_id=NEW.user_id AND day=NEW.day
      AND (state='granted' OR (state='pending' AND accept_until_ms>=NEW.created_ms))
  ) >= 24 THEN RAISE(ABORT, 'DAILY_LIMIT') END;
  SELECT CASE WHEN (
    SELECT MAX(expires_ms - NEW.created_ms, 0) FROM users WHERE id=NEW.user_id
  ) > 255600000 THEN RAISE(ABORT, 'VIP_CAP') END;
  SELECT CASE WHEN (
    SELECT last_grant_ms FROM users WHERE id=NEW.user_id
  ) > NEW.created_ms - 30000 THEN RAISE(ABORT, 'COOLDOWN') END;
END;
CREATE TRIGGER validate_reward BEFORE INSERT ON transactions
BEGIN
  SELECT CASE WHEN NOT EXISTS (
    SELECT 1 FROM intents WHERE id=NEW.intent_id AND user_id=NEW.user_id
      AND state='pending' AND NEW.event_ms>=created_ms-60000
      AND NEW.event_ms<=show_until_ms AND NEW.received_ms<=accept_until_ms
  ) THEN RAISE(ABORT, 'INVALID_INTENT') END;
END;
CREATE TRIGGER grant_reward AFTER INSERT ON transactions
BEGIN
  UPDATE users SET expires_ms=MAX(expires_ms,NEW.received_ms)+3600000,
    total_ads=total_ads+1,last_grant_ms=NEW.received_ms WHERE id=NEW.user_id;
  UPDATE intents SET state='granted',grant_ms=NEW.received_ms WHERE id=NEW.intent_id;
END;
