--liquibase formatted sql

-- A chain that a plugin hands over, while it is copied (ADR-0308). It has the shape of audit_chain_entry, and at the switch
-- the two change names, so millions of entries take their place in one short transaction. Nothing reads it before that, and
-- a release that does not know it is not affected. Outside a hand-over it is empty.

--changeset rahdar:feature-auditexport-0003-audit-chain-incoming splitStatements:true
CREATE TABLE audit_chain_incoming (
    seq bigint NOT NULL,
    pos_txid bigint,
    pos_seq bigint,
    event_id bigint,
    ts timestamp with time zone NOT NULL,
    kind text NOT NULL,
    prev_hash text NOT NULL,
    hash text NOT NULL,
    body text NOT NULL,
    CONSTRAINT pk_audit_chain_incoming PRIMARY KEY (seq),
    CONSTRAINT ck_audit_chain_incoming_kind CHECK (kind IN ('EVENT', 'GAP', 'ANCHOR')),
    CONSTRAINT ck_audit_chain_incoming_event
        CHECK (kind <> 'EVENT' OR (pos_txid IS NOT NULL AND pos_seq IS NOT NULL AND event_id IS NOT NULL))
)
WITH (fillfactor='100', autovacuum_vacuum_insert_scale_factor='0', autovacuum_vacuum_insert_threshold='5000',
    autovacuum_vacuum_scale_factor='0.05', autovacuum_analyze_scale_factor='0.02');

CREATE UNIQUE INDEX uq_audit_chain_incoming_position ON audit_chain_incoming (pos_txid, pos_seq) WHERE kind = 'EVENT';

CREATE INDEX ix_audit_chain_incoming_event ON audit_chain_incoming (event_id, seq DESC) WHERE kind = 'EVENT';
--rollback DROP TABLE audit_chain_incoming;
