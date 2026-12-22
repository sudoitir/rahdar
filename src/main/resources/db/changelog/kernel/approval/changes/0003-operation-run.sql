--liquibase formatted sql

-- One row for each change that ran through the gate, whether or not approvals are on: who, from where, what, and how it
-- ended. A change that was held first has the id of its held_operation. It keeps no parameters, only what a person reads.

--changeset rahdar:kernel-approval-0003-operation-run splitStatements:true
CREATE TABLE operation_run (
    started_at timestamp with time zone DEFAULT now() NOT NULL,
    ended_at timestamp with time zone,
    affected_count bigint,
    type_version integer NOT NULL,
    type text NOT NULL,
    state text DEFAULT 'RUNNING'::text NOT NULL,
    origin text NOT NULL,
    username text,
    token_name text,
    summary text NOT NULL,
    error text,
    display jsonb NOT NULL,
    approval jsonb,
    id uuid DEFAULT uuidv7() NOT NULL,
    user_id uuid,
    token_id uuid,
    cluster_id uuid,
    environment_id uuid,
    replica_id uuid NOT NULL,
    CONSTRAINT ck_operation_run_state CHECK ((state = ANY (ARRAY['RUNNING'::text, 'SUCCEEDED'::text, 'PARTIAL'::text, 'FAILED'::text, 'REFUSED'::text, 'OUTCOME_UNKNOWN'::text]))),
    CONSTRAINT ck_operation_run_origin CHECK ((origin = ANY (ARRAY['CONSOLE'::text, 'API'::text, 'AGENT'::text, 'SYSTEM'::text]))),
    CONSTRAINT ck_operation_run_ended CHECK (((state = 'RUNNING'::text) = (ended_at IS NULL)))
)
WITH (fillfactor='85', autovacuum_vacuum_scale_factor='0.05', autovacuum_analyze_scale_factor='0.05');

ALTER TABLE ONLY operation_run
    ADD CONSTRAINT pk_operation_run PRIMARY KEY (id);

CREATE INDEX ix_operation_run_user ON operation_run USING btree (user_id, id DESC);

CREATE INDEX ix_operation_run_cluster ON operation_run USING btree (cluster_id, id DESC);

CREATE INDEX ix_operation_run_running ON operation_run USING btree (started_at) WHERE (state = 'RUNNING'::text);

CREATE INDEX ix_operation_run_ended ON operation_run USING btree (ended_at) WHERE (ended_at IS NOT NULL);
--rollback DROP TABLE IF EXISTS operation_run;
