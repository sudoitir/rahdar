--liquibase formatted sql

-- A plugin that kept the audit trail hands it over (ADR-0308): one row for each plugin that does or has done so. While
-- done_at is null its chain is being copied; copied_seq is the last entry that is here and compared_seq the last entry of
-- the product's own chain that was looked for in the copy. Once done_at is set the plugin never starts again: its chain
-- goes on here. problem says why the copy stands still.

--changeset rahdar:kernel-auditfeed-0004-audit-hand-over splitStatements:true
CREATE TABLE audit_hand_over (
    started_at timestamp with time zone DEFAULT now() NOT NULL,
    done_at timestamp with time zone,
    first_seq bigint NOT NULL,
    copied_seq bigint NOT NULL,
    compared_seq bigint DEFAULT 0 NOT NULL,
    purged_txid bigint NOT NULL,
    purged_seq bigint NOT NULL,
    plugin_id text NOT NULL,
    started_by text NOT NULL,
    boundary_hash text NOT NULL,
    copied_hash text NOT NULL,
    problem text,
    CONSTRAINT pk_audit_hand_over PRIMARY KEY (plugin_id)
)
WITH (fillfactor='50', autovacuum_vacuum_scale_factor='0.0', autovacuum_vacuum_threshold='50');
--rollback DROP TABLE audit_hand_over;
