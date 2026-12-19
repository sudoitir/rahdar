--liquibase formatted sql

-- Each operator's search history: append-only, range-partitioned by day with no default partition (ADR-0193).
-- PartitionMaintainer creates the partitions from the PartitionSpec the module contributes, and retention drops them.
-- Expand only: a new table.

--changeset rahdar:feature-sql-0003-query-history
CREATE TABLE sql_query_history (
    ran_at timestamptz NOT NULL,
    duration_ms bigint,
    rows_returned bigint DEFAULT 0 NOT NULL,
    cluster_count integer NOT NULL,
    query text NOT NULL,
    outcome text NOT NULL,
    id uuid DEFAULT uuidv7() NOT NULL,
    user_id uuid NOT NULL,
    CONSTRAINT pk_sql_query_history PRIMARY KEY (id, ran_at),
    CONSTRAINT fk_sql_query_history_user FOREIGN KEY (user_id) REFERENCES app_user (id) ON DELETE CASCADE,
    CONSTRAINT ck_sql_query_history_outcome CHECK (outcome IN ('COMPLETE', 'PARTIAL', 'STOPPED', 'FAILED', 'REFUSED'))
) PARTITION BY RANGE (ran_at);
CREATE INDEX ix_sql_query_history_user ON sql_query_history (user_id, ran_at DESC);
--rollback DROP TABLE sql_query_history;
