--liquibase formatted sql

-- What each cluster can do, assessed by the replica that owns it and read by every replica (ADR-0258). A disposable
-- cache: losing a row costs one assessment. The previous release ignores the table.

--changeset rahdar:platform-clusters-0002-feature-ledger
CREATE TABLE cluster_feature_ledger (
    assessed_at timestamp with time zone NOT NULL,
    revision bigint NOT NULL,
    entries jsonb NOT NULL,
    cluster_id uuid NOT NULL,
    stale boolean DEFAULT false NOT NULL,
    CONSTRAINT pk_cluster_feature_ledger PRIMARY KEY (cluster_id),
    CONSTRAINT fk_cluster_feature_ledger_cluster FOREIGN KEY (cluster_id) REFERENCES cluster(id) ON DELETE CASCADE
) WITH (fillfactor = 85, autovacuum_vacuum_scale_factor = 0.02);

COMMENT ON TABLE cluster_feature_ledger IS 'One row per cluster: the verdict on every cluster feature a module declares, as the owning replica last assessed it. revision changes only when entries do.';

--rollback DROP TABLE cluster_feature_ledger;
