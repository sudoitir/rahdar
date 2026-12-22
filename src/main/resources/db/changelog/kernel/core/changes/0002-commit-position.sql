--liquibase formatted sql

-- Positions in commit order that survive a dump and restore (ADR-0296). A position was the id of the writing transaction,
-- and a restored database keeps the stored ids while its new server counts from a low number. A position is now that id
-- plus an offset, which the first write on every newly started server raises above everything written before.

--changeset rahdar:kernel-core-0002-commit-position splitStatements:true
CREATE TABLE commit_counter (
    reached bigint DEFAULT 0 NOT NULL,
    txid_offset bigint DEFAULT 0 NOT NULL,
    server_started timestamp with time zone,
    only_row boolean DEFAULT true NOT NULL,
    CONSTRAINT pk_commit_counter PRIMARY KEY (only_row),
    CONSTRAINT ck_commit_counter_single CHECK (only_row)
)
WITH (fillfactor='50');

COMMENT ON TABLE commit_counter IS 'What commit_position() adds to a transaction id. server_started names the server run the offset is for, and is null until the upgrade has looked at the stored positions.';

COMMENT ON COLUMN commit_counter.reached IS 'No position above this plus 2^31 has been given out.';

INSERT INTO commit_counter (reached) VALUES (0);

CREATE TABLE commit_counter_break (
    found_at timestamp with time zone DEFAULT now() NOT NULL,
    known_at timestamp with time zone,
    after_seq bigint NOT NULL,
    below xid8 NOT NULL,
    id bigint GENERATED ALWAYS AS IDENTITY,
    source text NOT NULL,
    CONSTRAINT pk_commit_counter_break PRIMARY KEY (id)
)
WITH (fillfactor='100');

COMMENT ON TABLE commit_counter_break IS 'A restore made before positions survived one: rows of source with a sequence above after_seq and a transaction id under below were written after it, and sort before records older than they are. Only such a row may be given a new position.';
--rollback DROP TABLE IF EXISTS commit_counter_break;
--rollback DROP TABLE IF EXISTS commit_counter;

-- The position of a row the current transaction writes. The first write after a server start takes the row lock until its
-- transaction ends; the others wait for it, and from then on the offset is fixed for as long as that server runs. 2^32 is
-- more than can be given out before reached moves, so what was written just before a dump is below it too.

--changeset rahdar:kernel-core-0002-commit-position-function splitStatements:false
CREATE FUNCTION commit_position() RETURNS xid8
    LANGUAGE plpgsql
    AS $$
DECLARE
    txid bigint := pg_current_xact_id()::text::bigint;
    c commit_counter%ROWTYPE;
BEGIN
    SELECT * INTO STRICT c FROM commit_counter;
    IF c.server_started IS NULL
            OR (c.server_started = pg_postmaster_start_time() AND txid + c.txid_offset <= c.reached + 2147483648) THEN
        RETURN (txid + c.txid_offset)::text::xid8;
    END IF;
    SELECT * INTO STRICT c FROM commit_counter FOR UPDATE;
    IF c.server_started <> pg_postmaster_start_time() THEN
        c.txid_offset := greatest(c.txid_offset, c.reached + 4294967296 - txid);
    ELSIF txid + c.txid_offset <= c.reached + 2147483648 THEN
        RETURN (txid + c.txid_offset)::text::xid8;
    END IF;
    UPDATE commit_counter
    SET server_started = pg_postmaster_start_time(), txid_offset = c.txid_offset, reached = txid + c.txid_offset;
    RETURN (txid + c.txid_offset)::text::xid8;
END
$$;
--rollback DROP FUNCTION IF EXISTS commit_position();

-- Every position under this one is settled: no transaction still running can commit a row there. On a server nothing was
-- written on yet, that is every row there is, since what comes next goes above them all. For the primary only.

--changeset rahdar:kernel-core-0002-commit-horizon splitStatements:false
CREATE FUNCTION commit_horizon() RETURNS xid8
    LANGUAGE sql STABLE
    AS $$
    SELECT CASE
        WHEN server_started <> pg_postmaster_start_time() THEN '9223372036854775807'::xid8
        ELSE (pg_snapshot_xmin(pg_current_snapshot())::text::bigint + txid_offset)::text::xid8
    END
    FROM commit_counter
$$;
--rollback DROP FUNCTION IF EXISTS commit_horizon();
