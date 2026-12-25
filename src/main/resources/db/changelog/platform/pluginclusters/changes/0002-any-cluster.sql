--liquibase formatted sql

-- One name for "is this cluster still registered", which the approvals and the alerts ask about an id they keep. A later
-- change of one of these columns' types has to replace the view first.

--changeset rahdar:platform-pluginclusters-0002-any-cluster
CREATE VIEW any_cluster AS
    SELECT id, name, environment_id FROM cluster
    UNION ALL
    SELECT id, name, environment_id FROM plugin_cluster;

COMMENT ON VIEW any_cluster IS 'Every registered cluster, of a broker or of a plugin''s kind. Ids are unique across both.';

--rollback DROP VIEW any_cluster;
