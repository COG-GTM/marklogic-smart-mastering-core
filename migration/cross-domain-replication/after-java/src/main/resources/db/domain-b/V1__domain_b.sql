-- SYNTHETIC EXAMPLE. Domain B: the released copies and a receipt per applied change.
CREATE TABLE record (
    id         text PRIMARY KEY,
    title      text,
    marking    text   NOT NULL,
    source_seq bigint NOT NULL
);

-- The newest change applied per source sequence number; lets domain B ignore a change that
-- arrives after a newer one, also when the newer one deleted the copy.
CREATE TABLE applied_change (
    source_seq bigint PRIMARY KEY,
    record_id  text        NOT NULL,
    op         text        NOT NULL CHECK (op IN ('UPSERT', 'DELETE')),
    applied_at timestamptz NOT NULL DEFAULT now()
);
