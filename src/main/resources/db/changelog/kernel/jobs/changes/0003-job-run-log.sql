--liquibase formatted sql

--changeset rahdar:kernel-jobs-0003-job-run-log splitStatements:true
CREATE TABLE job_run_log (
    started_at timestamp with time zone NOT NULL,
    completed_at timestamp with time zone NOT NULL,
    id bigint GENERATED ALWAYS AS IDENTITY,
    job_id text NOT NULL,
    outcome text NOT NULL,
    error text,
    CONSTRAINT pk_job_run_log PRIMARY KEY (id),
    CONSTRAINT ck_job_run_log_outcome CHECK (outcome IN ('SUCCEEDED', 'FAILED', 'TIMED_OUT', 'LOCK_LOST', 'INTERRUPTED'))
)
WITH (autovacuum_vacuum_scale_factor='0.0', autovacuum_vacuum_threshold='500');

CREATE INDEX ix_job_run_log_job ON job_run_log (job_id, id DESC);

COMMENT ON TABLE job_run_log IS 'The last runs of each installation-wide job, at most 50 a job: every run of one that runs every five minutes or less often, and only those that did not succeed of one that runs more often.';
--rollback DROP TABLE IF EXISTS job_run_log CASCADE;
