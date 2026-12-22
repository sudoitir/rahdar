--liquibase formatted sql

--changeset rahdar:kernel-jobs-0002-job-run splitStatements:true
CREATE TABLE job_run (
    completed_at timestamp with time zone NOT NULL,
    started_at timestamp with time zone,
    outcome text,
    job_id text NOT NULL,
    CONSTRAINT ck_job_run_outcome CHECK ((outcome = ANY (ARRAY['SUCCEEDED'::text, 'FAILED'::text, 'TIMED_OUT'::text])))
)
WITH (fillfactor='80', autovacuum_vacuum_scale_factor='0.0', autovacuum_vacuum_threshold='50');

ALTER TABLE ONLY job_run
    ADD CONSTRAINT pk_job_run PRIMARY KEY (job_id);

COMMENT ON TABLE job_run IS 'When each installation-wide job that runs every five minutes or less often last ended, so that a restart neither forgets a run that is due nor starts its interval again. A job that has not run yet has the time it was first scheduled and no outcome.';
--rollback DROP TABLE IF EXISTS job_run CASCADE;
