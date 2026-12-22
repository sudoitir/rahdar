--liquibase formatted sql

--changeset rahdar:platform-scrape-0002-metric-series splitStatements:true
CREATE TABLE metric_series (
    id bigint GENERATED ALWAYS AS IDENTITY NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    subject_kind text NOT NULL,
    subject_path text NOT NULL,
    metric text NOT NULL,
    cluster_id uuid NOT NULL,
    node_id uuid
);

ALTER TABLE ONLY metric_series
    ADD CONSTRAINT pk_metric_series PRIMARY KEY (id);

ALTER TABLE ONLY metric_series
    ADD CONSTRAINT uq_metric_series UNIQUE NULLS NOT DISTINCT (cluster_id, subject_kind, metric, subject_path, node_id);

COMMENT ON TABLE metric_series IS 'Every series once: what is measured, of what, where. The samples name it by its id.';
--rollback DROP TABLE IF EXISTS metric_series CASCADE;
