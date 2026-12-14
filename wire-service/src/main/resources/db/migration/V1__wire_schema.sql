CREATE TABLE demo_users (
    username text PRIMARY KEY,
    password_hash text NOT NULL,
    role text NOT NULL CHECK (role IN ('MAKER', 'CHECKER', 'COMPLIANCE'))
);

CREATE TABLE accounts (
    id uuid PRIMARY KEY,
    institution varchar(3) NOT NULL CHECK (institution ~ '^[0-9]{3}$'),
    transit varchar(5) NOT NULL CHECK (transit ~ '^[0-9]{5}$'),
    account_number varchar(34) NOT NULL,
    holder_name text NOT NULL,
    currency varchar(3) NOT NULL CHECK (currency IN ('CAD', 'USD')),
    available_balance numeric(19,2) NOT NULL CHECK (available_balance >= 0),
    reserved_balance numeric(19,2) NOT NULL DEFAULT 0 CHECK (reserved_balance >= 0),
    status text NOT NULL CHECK (status IN ('ACTIVE', 'FROZEN')),
    UNIQUE (institution, transit, account_number, currency)
);

CREATE TABLE wires (
    id uuid PRIMARY KEY,
    idempotency_key varchar(128) NOT NULL UNIQUE,
    request_hash char(64) NOT NULL,
    message_id varchar(35) NOT NULL UNIQUE,
    end_to_end_id varchar(35) NOT NULL UNIQUE,
    debtor_account_id uuid NOT NULL REFERENCES accounts(id),
    creditor_name text NOT NULL,
    creditor_institution varchar(3),
    creditor_transit varchar(5),
    creditor_account varchar(34),
    creditor_bic varchar(11),
    creditor_iban varchar(34),
    destination_key text NOT NULL,
    amount numeric(19,2) NOT NULL CHECK (amount > 0 AND amount <= 1000000),
    currency varchar(3) NOT NULL CHECK (currency IN ('CAD', 'USD')),
    purpose text NOT NULL,
    value_date date NOT NULL,
    status text NOT NULL CHECK (status IN ('RECEIVED', 'VALIDATED', 'PENDING_APPROVAL', 'APPROVED',
        'RELEASED', 'SETTLED', 'REJECTED', 'ON_HOLD', 'RETURNED')),
    hold_resume_status text CHECK (hold_resume_status IN ('RECEIVED', 'VALIDATED', 'PENDING_APPROVAL', 'APPROVED')),
    duplicate_suspected boolean NOT NULL DEFAULT false,
    duplicate_confirmed boolean NOT NULL DEFAULT false,
    created_by text NOT NULL REFERENCES demo_users(username),
    approved_by text REFERENCES demo_users(username),
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    version bigint NOT NULL DEFAULT 0 CHECK (version >= 0),
    pacs008 text,
    CHECK ((status = 'ON_HOLD') = (hold_resume_status IS NOT NULL)),
    CHECK (NOT duplicate_confirmed OR duplicate_suspected),
    CHECK (approved_by IS DISTINCT FROM created_by),
    CHECK ((creditor_bic IS NULL AND creditor_iban IS NULL AND creditor_institution IS NOT NULL
                AND creditor_transit IS NOT NULL AND creditor_account IS NOT NULL)
        OR (creditor_bic IS NOT NULL AND creditor_institution IS NULL AND creditor_transit IS NULL
                AND (creditor_account IS NULL) <> (creditor_iban IS NULL)))
);
CREATE INDEX wires_recency ON wires (created_at DESC, id DESC);
CREATE INDEX wires_status_recency ON wires (status, created_at DESC, id DESC);
CREATE INDEX wires_duplicate_candidates
    ON wires (debtor_account_id, destination_key, amount, currency, created_at);

CREATE TABLE wire_events (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    wire_id uuid NOT NULL REFERENCES wires(id),
    from_status text,
    to_status text NOT NULL,
    actor text NOT NULL REFERENCES demo_users(username),
    reason text NOT NULL,
    occurred_at timestamptz NOT NULL
);
CREATE INDEX wire_events_per_wire ON wire_events (wire_id, id);

CREATE FUNCTION guard_wire_events() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'wire_events is append-only' USING ERRCODE = '55000';
END;
$$;
CREATE TRIGGER wire_events_append_only BEFORE UPDATE OR DELETE OR TRUNCATE ON wire_events
    FOR EACH STATEMENT EXECUTE FUNCTION guard_wire_events();

CREATE TABLE sanctions_watchlist (normalized_name text PRIMARY KEY);
CREATE TABLE business_holidays (holiday_date date PRIMARY KEY, name text NOT NULL);
