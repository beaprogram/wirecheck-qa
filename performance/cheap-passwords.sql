-- Only for the contention profile. The published password stays the same and its bcrypt cost drops from 10 to 4.
-- At cost 10 the password check spaces requests out, and two payments rarely reach the database together.
CREATE EXTENSION pgcrypto;
UPDATE demo_users SET password_hash = crypt('WireCheck-Demo-Only!', gen_salt('bf', 4));
