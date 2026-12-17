-- VIEWER can only read. OPERATOR can reset a hosted demo. No seeded user has either role.
ALTER TABLE demo_users DROP CONSTRAINT demo_users_role_check;
ALTER TABLE demo_users ADD CONSTRAINT demo_users_role_check
    CHECK (role IN ('MAKER', 'CHECKER', 'COMPLIANCE', 'VIEWER', 'OPERATOR'));
