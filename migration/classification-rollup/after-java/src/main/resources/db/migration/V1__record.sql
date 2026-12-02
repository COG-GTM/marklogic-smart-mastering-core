-- SYNTHETIC EXAMPLE. Markings are stored as their rank: 1 = LEVEL-1 .. 4 = LEVEL-4.
CREATE TABLE record (
    id             text PRIMARY KEY,
    -- No foreign key on purpose: like the MarkLogic version, a child may be
    -- written before its parent, and children of a deleted record become top-level.
    parent_id      text,
    title          text,
    marking        smallint NOT NULL CHECK (marking BETWEEN 1 AND 4),
    rollup_marking smallint NOT NULL CHECK (rollup_marking BETWEEN 1 AND 4),
    CHECK (rollup_marking >= marking),
    CHECK (parent_id IS DISTINCT FROM id)
);

CREATE INDEX record_parent_id_idx ON record (parent_id);
