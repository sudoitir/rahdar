--liquibase formatted sql

--changeset rahdar:kernel-approval-0008-request-clusters
--comment: The other clusters a request acts on, for whoever is told about it. NULL when they are not known. Never read to decide.
ALTER TABLE held_operation ADD COLUMN also_cluster_ids uuid[];
--rollback ALTER TABLE held_operation DROP COLUMN also_cluster_ids;
