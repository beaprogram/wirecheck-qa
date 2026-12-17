-- Compares what the JMeter clients were told with what the database holds. Every line is check|expected|actual.
WITH load_wires AS (
    SELECT w.* FROM wires w JOIN accounts a ON a.id = w.debtor_account_id WHERE a.holder_name = 'MHB Load Fixture'
), load_events AS (
    SELECT e.* FROM wire_events e JOIN load_wires w ON w.id = e.wire_id
), expected_balances AS (
    -- Approved money is reserved. Released and settled money has left. Returned and rejected money is back.
    SELECT a.available_balance, a.reserved_balance,
        50000000.00 - coalesce(sum(w.amount) FILTER (WHERE w.status IN ('APPROVED', 'RELEASED', 'SETTLED')), 0) AS available,
        coalesce(sum(w.amount) FILTER (WHERE w.status = 'APPROVED'), 0) AS reserved
    FROM accounts a LEFT JOIN load_wires w ON w.debtor_account_id = a.id
    WHERE a.holder_name = 'MHB Load Fixture' GROUP BY a.id
)
SELECT 'Wires from distinct keys', :created, count(*) FROM load_wires WHERE idempotency_key LIKE 'P-%'
UNION ALL SELECT 'Wires from repeated keys', :repeated, count(*) FROM load_wires WHERE idempotency_key LIKE 'R-%'
UNION ALL SELECT 'Releases', :released, count(*) FROM load_events WHERE to_status = 'RELEASED'
UNION ALL SELECT 'Settlements', :settled, count(*) FROM load_events WHERE to_status = 'SETTLED'
UNION ALL SELECT 'Returns', :returned, count(*) FROM load_events WHERE to_status = 'RETURNED'
UNION ALL SELECT 'Status changes recorded twice', 0, count(*) FROM (
    SELECT 1 FROM load_events GROUP BY wire_id, to_status HAVING count(*) > 1) AS repeated
UNION ALL SELECT 'Suspected duplicates', 0, count(*) FROM load_wires WHERE duplicate_suspected
UNION ALL SELECT 'Accounts with a wrong balance', 0, count(*) FROM expected_balances
    WHERE available_balance <> available OR reserved_balance <> reserved
UNION ALL SELECT 'Available balance in total', sum(available), sum(available_balance) FROM expected_balances;
