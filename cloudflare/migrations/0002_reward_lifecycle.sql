ALTER TABLE intents ADD COLUMN phase TEXT NOT NULL DEFAULT 'legacy' CHECK(phase IN ('legacy','reserved','presenting','closed'));
ALTER TABLE intents ADD COLUMN block_until_ms INTEGER NOT NULL DEFAULT 0;
UPDATE intents SET block_until_ms=MIN(accept_until_ms,created_ms+600000) WHERE state='pending';
DROP TRIGGER reserve_intent;
CREATE TRIGGER reserve_intent BEFORE INSERT ON intents
BEGIN
  SELECT CASE WHEN EXISTS (
    SELECT 1 FROM intents WHERE user_id=NEW.user_id AND state='pending' AND accept_until_ms>=NEW.created_ms AND block_until_ms>=NEW.created_ms
  ) THEN RAISE(ABORT, 'PENDING_REWARD') END;
  SELECT CASE WHEN (
    SELECT COUNT(*) FROM intents WHERE user_id=NEW.user_id AND day=NEW.day
      AND (state='granted' OR (state IN ('pending','cancelled') AND accept_until_ms>=NEW.created_ms))
  ) >= 24 THEN RAISE(ABORT, 'DAILY_LIMIT') END;
  SELECT CASE WHEN (
    SELECT MAX(expires_ms - NEW.created_ms, 0) FROM users WHERE id=NEW.user_id
  ) + 3600000 * (
    SELECT COUNT(*) FROM intents WHERE user_id=NEW.user_id AND state IN ('pending','cancelled') AND accept_until_ms>=NEW.created_ms
  ) > 255600000 THEN RAISE(ABORT, 'VIP_CAP') END;
  SELECT CASE WHEN (
    SELECT last_grant_ms FROM users WHERE id=NEW.user_id
  ) > NEW.created_ms - 30000 THEN RAISE(ABORT, 'COOLDOWN') END;
END;
DROP TRIGGER validate_reward;
CREATE TRIGGER validate_reward BEFORE INSERT ON transactions
BEGIN
  SELECT CASE WHEN NOT EXISTS (
    SELECT 1 FROM intents WHERE id=NEW.intent_id AND user_id=NEW.user_id
      AND state IN ('pending','cancelled') AND NEW.event_ms>=created_ms-60000
      AND NEW.event_ms<=show_until_ms AND NEW.received_ms<=accept_until_ms
  ) THEN RAISE(ABORT, 'INVALID_INTENT') END;
  SELECT CASE WHEN (
    SELECT MAX(expires_ms - NEW.received_ms, 0) FROM users WHERE id=NEW.user_id
  ) > 255600000 THEN RAISE(ABORT, 'VIP_CAP') END;
END;
CREATE TRIGGER legacy_reservation_lock AFTER INSERT ON intents
WHEN NEW.phase='legacy'
BEGIN
  UPDATE intents SET block_until_ms=MIN(NEW.accept_until_ms,NEW.created_ms+600000) WHERE id=NEW.id;
END;
