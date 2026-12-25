--liquibase formatted sql

-- Clusters of a kind that a plugin adds. They are kept beside the broker clusters and not among them, so nothing that talks
-- to a broker ever meets one. Expand only: the previous release ignores the tables.

--changeset rahdar:platform-pluginclusters-0001-plugin-cluster
CREATE TABLE plugin_cluster (
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    revision bigint NOT NULL DEFAULT 0,
    config_version integer NOT NULL,
    name text NOT NULL,
    description text,
    plugin_id text NOT NULL,
    kind text NOT NULL,
    kind_label text NOT NULL,
    auth_type text NOT NULL,
    config jsonb NOT NULL,
    sealed bytea,
    certificate text,
    identity text,
    id uuid NOT NULL DEFAULT uuidv7(),
    environment_id uuid,
    CONSTRAINT pk_plugin_cluster PRIMARY KEY (id),
    CONSTRAINT uq_plugin_cluster_env_name UNIQUE (environment_id, name),
    CONSTRAINT fk_plugin_cluster_environment FOREIGN KEY (environment_id) REFERENCES environment (id) ON DELETE SET NULL
);

CREATE UNIQUE INDEX uq_plugin_cluster_identity ON plugin_cluster (kind, identity) WHERE identity IS NOT NULL;
CREATE INDEX ix_plugin_cluster_plugin ON plugin_cluster (plugin_id);

COMMENT ON TABLE plugin_cluster IS 'The registered clusters of the kinds that plugins add. They outlive the plugin.';
COMMENT ON COLUMN plugin_cluster.revision IS 'Counts the changes, so that two people editing at once do not overwrite each other.';
COMMENT ON COLUMN plugin_cluster.config_version IS 'The version of the kind''s fields that config was written with.';
COMMENT ON COLUMN plugin_cluster.kind_label IS 'The kind''s name as the plugin last gave it, for when the plugin is off.';
COMMENT ON COLUMN plugin_cluster.config IS 'The values of the fields that are not secret.';
COMMENT ON COLUMN plugin_cluster.sealed IS 'The secret fields as one encrypted object. NULL when there are none.';
COMMENT ON COLUMN plugin_cluster.certificate IS 'The name of the certificate it is reached with.';
COMMENT ON COLUMN plugin_cluster.identity IS 'What it calls itself, so that it is not registered twice.';

--rollback DROP TABLE plugin_cluster;

--changeset rahdar:platform-pluginclusters-0001-plugin-cluster-state
CREATE TABLE plugin_cluster_state (
    observed_at timestamptz,
    changed_at timestamptz,
    last_ok_at timestamptz,
    check_ms double precision,
    health text NOT NULL,
    cause text,
    version text,
    facts jsonb,
    cluster_id uuid NOT NULL,
    CONSTRAINT pk_plugin_cluster_state PRIMARY KEY (cluster_id),
    CONSTRAINT fk_plugin_cluster_state_cluster FOREIGN KEY (cluster_id) REFERENCES plugin_cluster (id) ON DELETE CASCADE
)
WITH (fillfactor = 80, autovacuum_vacuum_scale_factor = 0.02, autovacuum_vacuum_threshold = 50);

COMMENT ON TABLE plugin_cluster_state IS 'What the last look at each one found.';
COMMENT ON COLUMN plugin_cluster_state.changed_at IS 'When its health last changed.';
COMMENT ON COLUMN plugin_cluster_state.last_ok_at IS 'When it last answered.';

--rollback DROP TABLE plugin_cluster_state;

--changeset rahdar:platform-pluginclusters-0001-plugin-cluster-lease
CREATE TABLE plugin_cluster_lease (
    expires_at timestamptz NOT NULL,
    replica_id uuid NOT NULL,
    cluster_id uuid NOT NULL,
    CONSTRAINT pk_plugin_cluster_lease PRIMARY KEY (cluster_id),
    CONSTRAINT fk_plugin_cluster_lease_cluster FOREIGN KEY (cluster_id) REFERENCES plugin_cluster (id) ON DELETE CASCADE
)
WITH (fillfactor = 50, autovacuum_vacuum_scale_factor = 0.0, autovacuum_vacuum_threshold = 50);

COMMENT ON TABLE plugin_cluster_lease IS 'The replica that looks after each one, as cluster_lease is for the brokers.';

--rollback DROP TABLE plugin_cluster_lease;
