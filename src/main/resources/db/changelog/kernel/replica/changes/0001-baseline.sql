--liquibase formatted sql

-- The kernel/replica module's schema (ADR-0192): the final shape of its tables, written in one file.
-- Column order (non-negotiable #7), storage parameters, keys and indexes are as they are meant to be.
-- Frozen at the baseline release (ADR-0254): never edit this file; a schema change is a new changeset in changes/.

--changeset rahdar:kernel-replica-0001-baseline splitStatements:true
CREATE TABLE rahdar_replica (
    started_at timestamp with time zone NOT NULL,
    heartbeat_at timestamp with time zone NOT NULL,
    stopped_at timestamp with time zone,
    host text NOT NULL,
    version text NOT NULL,
    state text NOT NULL,
    id uuid DEFAULT uuidv7() NOT NULL,
    CONSTRAINT ck_rahdar_replica_state CHECK ((state = ANY (ARRAY['starting'::text, 'ready'::text, 'draining'::text, 'stopped'::text])))
)
WITH (fillfactor='50', autovacuum_vacuum_scale_factor='0.0', autovacuum_vacuum_threshold='50');

ALTER TABLE ONLY rahdar_replica
    ADD CONSTRAINT pk_rahdar_replica PRIMARY KEY (id);
--rollback DROP TABLE IF EXISTS rahdar_replica CASCADE;
