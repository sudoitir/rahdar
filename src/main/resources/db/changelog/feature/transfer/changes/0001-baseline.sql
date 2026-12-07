--liquibase formatted sql

-- The feature/transfer module's schema (ADR-0192): the final shape of its tables, written in one file.
-- Column order (non-negotiable #7), storage parameters, keys and indexes are as they are meant to be.
-- Frozen at the baseline release (ADR-0254): never edit this file; a schema change is a new changeset in changes/.

--changeset rahdar:feature-transfer-0001-baseline splitStatements:true
CREATE TABLE transfer_copied (
    message_id bigint NOT NULL,
    run_id uuid NOT NULL
)
WITH (fillfactor='100', autovacuum_vacuum_scale_factor='0.01', autovacuum_analyze_scale_factor='0.01', autovacuum_vacuum_cost_delay='2');

-- A log run (engine LOG) is a cursor over pinned offsets (ADR-0243): source_subscription holds its source topic,
-- target_subscription its target topic (null for a re-drive, which resolves a target per record), the node columns
-- are null because a log is read as one, copied is delivered, missing is not_transferred and in_doubt is the
-- number of records a crash left possibly duplicated, and unresolved_from is the first offset of a re-drive
-- that no topic was known for (the span counts as re-driven only before it).
CREATE TABLE transfer_log_cursor (
    from_offset bigint NOT NULL,
    until_offset bigint NOT NULL,
    next_offset bigint NOT NULL,
    copied bigint DEFAULT 0 NOT NULL,
    missing bigint DEFAULT 0 NOT NULL,
    in_doubt_until bigint,
    unresolved_from bigint,
    target_end_before bigint,
    target_end_after bigint,
    partition integer NOT NULL,
    run_id uuid NOT NULL
)
WITH (fillfactor='70', autovacuum_vacuum_scale_factor='0.02', autovacuum_analyze_scale_factor='0.02', autovacuum_vacuum_cost_delay='2');

CREATE TABLE transfer_run (
    t0 timestamp with time zone NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    expires_at timestamp with time zone NOT NULL,
    started_at timestamp with time zone,
    updated_at timestamp with time zone,
    finished_at timestamp with time zone,
    estimate bigint,
    estimate_bytes bigint,
    staged bigint DEFAULT 0 NOT NULL,
    delivered bigint DEFAULT 0 NOT NULL,
    not_transferred bigint DEFAULT 0 NOT NULL,
    expired bigint DEFAULT 0 NOT NULL,
    returned bigint DEFAULT 0 NOT NULL,
    bytes bigint DEFAULT 0 NOT NULL,
    audit_event_id bigint,
    target_audit_event_id bigint,
    stop_requested_at timestamp with time zone,
    id_cursor integer DEFAULT 0 NOT NULL,
    in_doubt bigint DEFAULT 0 NOT NULL,
    mode text NOT NULL,
    engine text DEFAULT 'RELAY'::text NOT NULL,
    purpose text,
    state text NOT NULL,
    source_subscription text NOT NULL,
    source_destination text,
    source_native_attributes jsonb DEFAULT '{}'::jsonb NOT NULL,
    source_node_name text,
    source_native_node_id text,
    target_subscription text,
    target_destination text,
    target_native_attributes jsonb DEFAULT '{}'::jsonb NOT NULL,
    target_node_name text,
    target_native_node_id text,
    plan_hash text NOT NULL,
    username text NOT NULL,
    last_error text,
    error_snippet text,
    selection jsonb NOT NULL,
    findings jsonb NOT NULL,
    id uuid DEFAULT uuidv7() NOT NULL,
    source_cluster_id uuid NOT NULL,
    source_node_id uuid,
    target_cluster_id uuid NOT NULL,
    target_node_id uuid,
    operator_id uuid,
    same_node boolean NOT NULL,
    override_cap boolean DEFAULT false NOT NULL,
    replica_id uuid,
    previewed_by uuid,
    CONSTRAINT ck_transfer_run_mode CHECK ((mode = ANY (ARRAY['MOVE'::text, 'COPY'::text]))),
    CONSTRAINT ck_transfer_run_state CHECK ((state = ANY (ARRAY['PREVIEWED'::text, 'RUNNING'::text, 'WAITING_FOR_CAPACITY'::text, 'RETURNING'::text, 'SUCCEEDED'::text, 'PARTIAL'::text, 'STOPPED'::text, 'INTERRUPTED'::text, 'FAILED'::text, 'RETURNED'::text, 'DONE'::text]))),
    CONSTRAINT ck_transfer_run_engine CHECK ((engine = ANY (ARRAY['RELAY'::text, 'LOG'::text]))),
    CONSTRAINT ck_transfer_run_purpose CHECK (((purpose IS NULL) OR (purpose = ANY (ARRAY['COPY'::text, 'REDRIVE'::text]))))
)
WITH (fillfactor='80', autovacuum_vacuum_scale_factor='0.02', autovacuum_analyze_scale_factor='0.02', autovacuum_vacuum_cost_delay='2');

ALTER TABLE ONLY transfer_copied
    ADD CONSTRAINT pk_transfer_copied PRIMARY KEY (run_id, message_id);

ALTER TABLE ONLY transfer_run
    ADD CONSTRAINT pk_transfer_run PRIMARY KEY (id);

ALTER TABLE ONLY transfer_log_cursor
    ADD CONSTRAINT pk_transfer_log_cursor PRIMARY KEY (run_id, partition);

CREATE INDEX ix_transfer_run_preview_expiry ON transfer_run USING btree (expires_at) WHERE (state = 'PREVIEWED'::text);

CREATE INDEX ix_transfer_run_source ON transfer_run USING btree (source_cluster_id, created_at DESC);

CREATE INDEX ix_transfer_run_target ON transfer_run USING btree (target_cluster_id, created_at DESC);

CREATE UNIQUE INDEX ux_transfer_run_active ON transfer_run USING btree (source_cluster_id, source_subscription) WHERE (state = ANY (ARRAY['RUNNING'::text, 'WAITING_FOR_CAPACITY'::text, 'RETURNING'::text]));

ALTER TABLE ONLY transfer_copied
    ADD CONSTRAINT fk_transfer_copied_run FOREIGN KEY (run_id) REFERENCES transfer_run(id) ON DELETE CASCADE;

ALTER TABLE ONLY transfer_run
    ADD CONSTRAINT fk_transfer_run_source_cluster FOREIGN KEY (source_cluster_id) REFERENCES cluster(id) ON DELETE CASCADE;

ALTER TABLE ONLY transfer_run
    ADD CONSTRAINT fk_transfer_run_target_cluster FOREIGN KEY (target_cluster_id) REFERENCES cluster(id) ON DELETE CASCADE;
ALTER TABLE ONLY transfer_log_cursor
    ADD CONSTRAINT fk_transfer_log_cursor_run FOREIGN KEY (run_id) REFERENCES transfer_run(id) ON DELETE CASCADE;
--rollback DROP TABLE IF EXISTS transfer_log_cursor CASCADE;
--rollback DROP TABLE IF EXISTS transfer_run CASCADE;
--rollback DROP TABLE IF EXISTS transfer_copied CASCADE;
