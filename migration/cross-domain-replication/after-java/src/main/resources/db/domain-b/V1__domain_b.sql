-- SYNTHETIC EXAMPLE. Domain B: the released copies and a receipt per applied change.
CREATE TABLE record (
    id         text PRIMARY KEY,
    title      text,
    marking    text   NOT NULL,
    source_seq bigint NOT NULL
);

-- Makes delivery idempotent: a change that is delivered twice is applied once.
CREATE TABLE applied_change (
    source_seq bigint PRIMARY KEY,
    record_id  text        NOT NULL,
    op         text        NOT NULL CHECK (op IN ('UPSERT', 'DELETE')),
    applied_at timestamptz NOT NULL DEFAULT now()
);
