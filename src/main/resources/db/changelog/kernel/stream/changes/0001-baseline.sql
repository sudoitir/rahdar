--liquibase formatted sql

-- The kernel/stream module's schema (ADR-0192): the final shape of its tables, written in one file.
-- Column order (non-negotiable #7), storage parameters, keys and indexes are as they are meant to be.
-- Frozen at the baseline release (ADR-0254): never edit this file; a schema change is a new changeset in changes/.

--changeset rahdar:kernel-stream-0001-baseline splitStatements:true
CREATE UNLOGGED TABLE stream_ticket (
    expires_at timestamp with time zone NOT NULL,
    kind text NOT NULL,
    owner text NOT NULL,
    payload text NOT NULL,
    id uuid NOT NULL,
    cluster_id uuid NOT NULL
)
WITH (autovacuum_vacuum_scale_factor='0.0', autovacuum_vacuum_threshold='50', vacuum_truncate='false');

ALTER TABLE ONLY stream_ticket
    ADD CONSTRAINT pk_stream_ticket PRIMARY KEY (id);

CREATE INDEX ix_stream_ticket_expires_at ON stream_ticket USING btree (expires_at);
--rollback DROP TABLE IF EXISTS stream_ticket CASCADE;
