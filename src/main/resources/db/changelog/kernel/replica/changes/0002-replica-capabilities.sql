--liquibase formatted sql

-- What the release of each replica does that an older one does not, so that nothing starts to rely on it while an older
-- one runs. A release from before this column writes nothing here, and the default says that it has none.

--changeset rahdar:kernel-replica-0002-replica-capabilities splitStatements:true
ALTER TABLE rahdar_replica ADD COLUMN capabilities text[] DEFAULT '{}'::text[] NOT NULL;
--rollback ALTER TABLE rahdar_replica DROP COLUMN IF EXISTS capabilities;
