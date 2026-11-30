-- Gamebooster VIP 12 rewards/day, +2h each, 24h max banked.
-- Apply after backing up D1; preserves existing user balances and intents.
-- An existing V3 installation still has the 6/day triggers until migration.
DROP TRIGGER IF EXISTS reserve_intent;
DROP TRIGGER IF EXISTS validate_reward;
DROP TRIGGER IF EXISTS grant_reward;

CREATE TRIGGER reserve_intent BEFORE INSERT ON intents
BEGIN
  SELECT CASE WHEN EXISTS (
    SELECT 1 FROM intents WHERE user_id=NEW.user_id AND state='pending'
      AND accept_until_ms>=NEW.created_ms AND block_until_ms>=NEW.created_ms
  ) THEN RAISE(ABORT, 'PENDING_REWARD') END;

  SELECT CASE WHEN (
    SELECT COUNT(*) FROM intents WHERE user_id=NEW.user_id AND day=NEW.day
      AND (state='granted' OR
        (state IN ('pending','cancelled') AND accept_until_ms>=NEW.created_ms))
  ) >= 12 THEN RAISE(ABORT, 'DAILY_LIMIT') END;

  -- Count all still-valid SSV reservations against the 24h banked cap.
  SELECT CASE WHEN (
    SELECT MAX(expires_ms-NEW.created_ms,0) FROM users WHERE id=NEW.user_id
  ) + 7200000 * (
    SELECT COUNT(*) FROM intents WHERE user_id=NEW.user_id
      AND state IN ('pending','cancelled') AND accept_until_ms>=NEW.created_ms
  ) > 79200000 THEN RAISE(ABORT, 'VIP_CAP') END;

  SELECT CASE WHEN (
    SELECT last_grant_ms FROM users WHERE id=NEW.user_id
  ) > NEW.created_ms-30000 THEN RAISE(ABORT, 'COOLDOWN') END;
END;

CREATE TRIGGER validate_reward BEFORE INSERT ON transactions
BEGIN
  SELECT CASE WHEN NOT EXISTS (
    SELECT 1 FROM intents WHERE id=NEW.intent_id AND user_id=NEW.user_id
      AND state IN ('pending','cancelled') AND NEW.event_ms>=created_ms-60000
      AND NEW.event_ms<=show_until_ms AND NEW.received_ms<=accept_until_ms
  ) THEN RAISE(ABORT, 'INVALID_INTENT') END;

  SELECT CASE WHEN (
    SELECT MAX(expires_ms-NEW.received_ms,0) FROM users WHERE id=NEW.user_id
  ) > 79200000 THEN RAISE(ABORT, 'VIP_CAP') END;
END;

CREATE TRIGGER grant_reward AFTER INSERT ON transactions
BEGIN
  UPDATE users SET expires_ms=MAX(expires_ms,NEW.received_ms)+7200000,
    total_ads=total_ads+1,last_grant_ms=NEW.received_ms WHERE id=NEW.user_id;
  UPDATE intents SET state='granted',grant_ms=NEW.received_ms
    WHERE id=NEW.intent_id;
END;
