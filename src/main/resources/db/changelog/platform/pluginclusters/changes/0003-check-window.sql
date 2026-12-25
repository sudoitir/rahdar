--liquibase formatted sql

-- How often somebody checked a connection lately, so that the check is no way to guess a password or to search a network.
-- The counts are short-lived and are lost without harm when the database crashes.

--changeset rahdar:platform-pluginclusters-0003-check-window
CREATE UNLOGGED TABLE plugin_cluster_check_window (
    ends_at timestamptz NOT NULL,
    count integer NOT NULL,
    key text NOT NULL,
    CONSTRAINT pk_plugin_cluster_check_window PRIMARY KEY (key)
)
WITH (fillfactor = 80, autovacuum_vacuum_scale_factor = 0.02, autovacuum_vacuum_threshold = 50, vacuum_truncate = false);

COMMENT ON TABLE plugin_cluster_check_window IS 'Recent connection checks of plugin clusters, counted for each user and server.';
COMMENT ON COLUMN plugin_cluster_check_window.ends_at IS 'When the count starts again.';

--rollback DROP TABLE plugin_cluster_check_window;
