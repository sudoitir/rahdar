--liquibase formatted sql

--changeset rahdar:kernel-approval-0008-request-clusters
--comment: The other clusters a request acts on, for whoever is told about it. NULL when they are not known. Never read to decide.
ALTER TABLE held_operation ADD COLUMN also_cluster_ids uuid[];
--rollback ALTER TABLE held_operation DROP COLUMN also_cluster_ids;

-- As held_operation_guard keeps the rest of what was requested. A trigger of its own, so that that function is not written
-- out twice more for one column.
--changeset rahdar:kernel-approval-0008-request-clusters-guard splitStatements:false
CREATE FUNCTION held_operation_clusters_guard() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    RAISE EXCEPTION 'held operation %: what was requested never changes', OLD.id
        USING ERRCODE = 'check_violation';
END
$$;
--rollback DROP FUNCTION IF EXISTS held_operation_clusters_guard CASCADE;

--changeset rahdar:kernel-approval-0008-request-clusters-guard-trigger splitStatements:true
CREATE TRIGGER tg_held_operation_clusters_guard BEFORE UPDATE ON held_operation FOR EACH ROW WHEN (NEW.also_cluster_ids IS DISTINCT FROM OLD.also_cluster_ids) EXECUTE FUNCTION held_operation_clusters_guard();
--rollback DROP TRIGGER IF EXISTS tg_held_operation_clusters_guard ON held_operation;
