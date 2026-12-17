-- Five synthetic debtor accounts. The pool is small so that payments often change the same balance at the same time.
INSERT INTO accounts (id, institution, transit, account_number, holder_name, currency, available_balance, status)
SELECT ('00000000-0000-4000-8000-000000' || number)::uuid, '000', '00008', number::text, 'MHB Load Fixture', 'CAD', 50000000.00, 'ACTIVE'
FROM generate_series(900001, 900005) AS number;
