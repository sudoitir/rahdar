--liquibase formatted sql

--changeset rahdar:platform-clusters-0005-feature-refusal
-- Expand: a new table the previous release ignores. It goes on writing cluster.management_write_*, whose UNAVAILABLE is
-- no longer read, because it does not say which feature was refused.
CREATE TABLE cluster_feature_refusal (
    refused_at timestamp with time zone NOT NULL,
    feature text NOT NULL,
    reason text NOT NULL,
    account text NOT NULL,
    cluster_id uuid NOT NULL,
    CONSTRAINT pk_cluster_feature_refusal PRIMARY KEY (cluster_id, feature),
    CONSTRAINT fk_cluster_feature_refusal_cluster FOREIGN KEY (cluster_id) REFERENCES cluster(id) ON DELETE CASCADE
);

COMMENT ON TABLE cluster_feature_refusal IS 'One row per cluster feature whose last attempt the broker refused for the connection''s account. A later success of the feature, an edit of the connection, or a new check removes it.';

COMMENT ON COLUMN cluster_feature_refusal.account IS 'A digest of the connection''s stored, encrypted accounts when the broker refused. A row for other accounts than the current ones says nothing: the previous release edits a connection without knowing this table.';

--rollback DROP TABLE cluster_feature_refusal;
