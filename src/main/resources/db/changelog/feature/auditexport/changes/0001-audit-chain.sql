--liquibase formatted sql

-- The hash chain over the audit trail (ADR-0304).
--
-- audit_chain_entry: seq is dense from 1, and hash = SHA-256(prev_hash || "\n" || body) in lower-case hex, so an entry
-- that is changed, removed or put in between breaks every link after it. An EVENT holds one audit record in canonical
-- JSON; a record that got its outcome later is another EVENT with the same event_id at a later position. A GAP says that
-- records were lost before they were chained. An ANCHOR repeats the head. pos_txid and pos_seq are the record's position in
-- the trail. Entries are only added, and removed from the oldest on. seq is the writer's to give, so entries written
-- elsewhere can be added as they are.
--
-- audit_chain: one row that whoever writes locks. head_* is the newest entry. first_seq is the oldest entry still held,
-- and boundary_hash the hash of the one before it, which it links to. purged_* is the position in the trail up to which
-- records have no entry: retention removed it, or they were older than that when the chain began. accounted_to is the time of the newest record the chain has an entry for, or says is lost.
--
-- audit_chain_verification: progress says how far a run is and what it found; heads are the ones to compare with.
-- recorded says that its audit event has the outcome too.

--changeset rahdar:feature-auditexport-0001-audit-chain splitStatements:true
CREATE TABLE audit_chain_entry (
    seq bigint NOT NULL,
    pos_txid bigint,
    pos_seq bigint,
    event_id bigint,
    ts timestamp with time zone NOT NULL,
    kind text NOT NULL,
    prev_hash text NOT NULL,
    hash text NOT NULL,
    body text NOT NULL,
    CONSTRAINT pk_audit_chain_entry PRIMARY KEY (seq),
    CONSTRAINT ck_audit_chain_entry_kind CHECK (kind IN ('EVENT', 'GAP', 'ANCHOR')),
    CONSTRAINT ck_audit_chain_entry_event
        CHECK (kind <> 'EVENT' OR (pos_txid IS NOT NULL AND pos_seq IS NOT NULL AND event_id IS NOT NULL))
)
WITH (fillfactor='100', autovacuum_vacuum_insert_scale_factor='0', autovacuum_vacuum_insert_threshold='5000',
    autovacuum_vacuum_scale_factor='0.05', autovacuum_analyze_scale_factor='0.02');

CREATE UNIQUE INDEX uq_audit_chain_entry_position ON audit_chain_entry (pos_txid, pos_seq) WHERE kind = 'EVENT';

CREATE INDEX ix_audit_chain_entry_event ON audit_chain_entry (event_id, seq DESC) WHERE kind = 'EVENT';

CREATE TABLE audit_chain (
    switched_at timestamp with time zone,
    accounted_to timestamp with time zone,
    purged_at timestamp with time zone,
    head_seq bigint DEFAULT 0 NOT NULL,
    first_seq bigint DEFAULT 1 NOT NULL,
    purged_txid bigint DEFAULT 0 NOT NULL,
    purged_seq bigint DEFAULT 0 NOT NULL,
    head_hash text DEFAULT repeat('0', 64) NOT NULL,
    boundary_hash text DEFAULT repeat('0', 64) NOT NULL,
    switched_by text,
    running boolean DEFAULT false NOT NULL,
    only_row boolean DEFAULT true NOT NULL,
    CONSTRAINT pk_audit_chain PRIMARY KEY (only_row),
    CONSTRAINT ck_audit_chain_single CHECK (only_row)
)
WITH (fillfactor='50', autovacuum_vacuum_scale_factor='0.0', autovacuum_vacuum_threshold='50');

INSERT INTO audit_chain DEFAULT VALUES;

CREATE TABLE audit_chain_verification (
    requested_at timestamp with time zone DEFAULT now() NOT NULL,
    finished_at timestamp with time zone,
    audit_event_id bigint,
    version integer DEFAULT 0 NOT NULL,
    status text NOT NULL,
    requested_by text NOT NULL,
    heads jsonb NOT NULL,
    progress jsonb NOT NULL,
    id uuid DEFAULT uuidv7() NOT NULL,
    recorded boolean DEFAULT false NOT NULL,
    CONSTRAINT pk_audit_chain_verification PRIMARY KEY (id),
    CONSTRAINT ck_audit_chain_verification_status
        CHECK (status IN ('RUNNING', 'VERIFIED', 'VERIFIED_WITHIN_RETENTION', 'INCOMPLETE', 'BROKEN', 'CANCELLED', 'FAILED'))
)
WITH (fillfactor='80', autovacuum_vacuum_scale_factor='0.05', autovacuum_vacuum_threshold='50');

CREATE UNIQUE INDEX uq_audit_chain_verification_running ON audit_chain_verification (status) WHERE status = 'RUNNING';
--rollback DROP TABLE audit_chain_verification;
--rollback DROP TABLE audit_chain;
--rollback DROP TABLE audit_chain_entry;
