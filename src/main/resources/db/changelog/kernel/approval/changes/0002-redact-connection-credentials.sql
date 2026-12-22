--liquibase formatted sql

-- The readable copy of a held Kafka cluster registration or connection edit kept the schema registry's and Kafka
-- Connect's credentials. This masks them in the rows already stored. The sealed copy, which is what runs after an
-- approval, is not touched, so open requests still run. The guard that keeps a request from ever changing is off for
-- this changeset only, inside its transaction.

--changeset rahdar:kernel-approval-0002-redact-connection-credentials splitStatements:true
ALTER TABLE held_operation DISABLE TRIGGER tg_held_operation_guard;

UPDATE held_operation
SET params = jsonb_set(params, '{connection,registryCredentials}', '"[redacted]"')
WHERE type IN ('cluster.register', 'cluster.update')
  AND jsonb_typeof(params #> '{connection,registryCredentials}') = 'string';

UPDATE held_operation
SET params = jsonb_set(params, '{connection,connectCredentials}', '"[redacted]"')
WHERE type IN ('cluster.register', 'cluster.update')
  AND jsonb_typeof(params #> '{connection,connectCredentials}') = 'string';

ALTER TABLE held_operation ENABLE TRIGGER tg_held_operation_guard;
--rollback SELECT 1;
