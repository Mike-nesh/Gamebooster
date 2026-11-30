SELECT i.id, i.state, i.created_ms, i.accept_until_ms, i.grant_ms,
       t.transaction_id, t.event_ms, t.received_ms
FROM intents AS i
LEFT JOIN transactions AS t ON t.intent_id=i.id
ORDER BY i.created_ms DESC
LIMIT 50;
