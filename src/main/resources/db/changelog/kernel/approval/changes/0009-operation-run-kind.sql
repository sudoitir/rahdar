--liquibase formatted sql

-- What kind of change a run was, how much it was expected to affect and where else it acted, so that a policy can be tried
-- on what was changed lately. NULL when not known, as for a run of an earlier release.
--changeset rahdar:kernel-approval-0009-operation-run-kind splitStatements:true
ALTER TABLE operation_run
    ADD COLUMN effect_count bigint,
    ADD COLUMN traits text[],
    ADD COLUMN effect_unit text,
    ADD COLUMN also_cluster_ids uuid[];
--rollback ALTER TABLE operation_run DROP COLUMN traits, DROP COLUMN effect_count, DROP COLUMN effect_unit, DROP COLUMN also_cluster_ids;
