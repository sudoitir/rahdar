--liquibase formatted sql

-- The clusters a file declares, which the console then does not edit. Expand only: the previous release ignores the table.

--changeset rahdar:platform-clusters-0011-declared-cluster
CREATE TABLE declared_cluster (
    applied_at timestamptz NOT NULL,
    name text NOT NULL,
    environment text,
    sealed bytea NOT NULL,
    cluster_id uuid NOT NULL,
    CONSTRAINT pk_declared_cluster PRIMARY KEY (cluster_id),
    CONSTRAINT uq_declared_cluster_name UNIQUE (name),
    CONSTRAINT fk_declared_cluster_cluster FOREIGN KEY (cluster_id) REFERENCES cluster (id) ON DELETE CASCADE
);

COMMENT ON TABLE declared_cluster IS 'The clusters that a file declares, as they were last applied.';
COMMENT ON COLUMN declared_cluster.environment IS 'The name of the environment the file gives. NULL leaves it to the console.';
COMMENT ON COLUMN declared_cluster.sealed IS 'A digest of the declaration with its secrets, encrypted, so that a password cannot be guessed from it.';

--rollback DROP TABLE declared_cluster;
