-- SYNTHETIC EXAMPLE. Domain A: records, the outbox (change feed) and the audit trail.
CREATE TABLE record (
    id             text PRIMARY KEY,
    title          text,
    -- free text on purpose: a missing or unknown marking must be withheld, not rejected
    marking        text,
    release_hold   boolean NOT NULL DEFAULT false,
    internal_notes text
);

-- One row per change, written in the same transaction as the change itself.
CREATE TABLE outbox (
    seq             bigserial PRIMARY KEY,
    record_id       text        NOT NULL,
    created_at      timestamptz NOT NULL DEFAULT now(),
    status          text        NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'DONE')),
    attempts        integer     NOT NULL DEFAULT 0,
    last_attempt_at timestamptz,
    next_attempt_at timestamptz NOT NULL DEFAULT now(),
    last_error      text,
    completed_at    timestamptz
);
CREATE INDEX outbox_due_idx ON outbox (next_attempt_at, seq) WHERE status = 'PENDING';
CREATE INDEX outbox_record_idx ON outbox (record_id, seq);

-- Release policy per target. A target with no row receives nothing.
CREATE TABLE release_policy (
    target       text PRIMARY KEY,
    ceiling      text    NOT NULL,
    redact_notes boolean NOT NULL DEFAULT true
);
INSERT INTO release_policy (target, ceiling, redact_notes) VALUES ('domain-b', 'LEVEL-2', true);

-- Append-only: one row per evaluation of the release rules (so one per delivery attempt).
CREATE TABLE release_audit (
    id         bigserial PRIMARY KEY,
    record_id  text        NOT NULL,
    target     text        NOT NULL,
    outcome    text        NOT NULL CHECK (outcome IN ('RELEASED', 'WITHHELD', 'RECALLED')),
    rule       text        NOT NULL,
    marking    text,
    outbox_seq bigint      NOT NULL,
    at         timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX release_audit_record_idx ON release_audit (record_id, target, id);
