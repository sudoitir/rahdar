--liquibase formatted sql

-- A message id is an opaque string (ActiveMQ Classic ids are not numbers). Expand: transfer_copied gains message_ref and
-- a surrogate key, and message_id stops being the key and may be null. The new code writes both columns (message_id
-- only when the id is numeric) and reads message_ref, falling back to message_id for a row written before. The previous
-- release keeps writing message_id alone, so uniqueness is held by an index over whichever of the two is set. A later
-- release contracts message_id.

--changeset rahdar:feature-transfer-0002-copied-message-ref
ALTER TABLE transfer_copied ADD COLUMN message_ref text;
ALTER TABLE transfer_copied ADD COLUMN id bigint GENERATED ALWAYS AS IDENTITY;
--rollback ALTER TABLE transfer_copied DROP COLUMN id;
--rollback ALTER TABLE transfer_copied DROP COLUMN message_ref;

--changeset rahdar:feature-transfer-0002-copied-id-index runInTransaction:false
CREATE UNIQUE INDEX CONCURRENTLY uq_transfer_copied_id ON transfer_copied (id);
--rollback DROP INDEX CONCURRENTLY IF EXISTS uq_transfer_copied_id;

--changeset rahdar:feature-transfer-0002-copied-key
ALTER TABLE transfer_copied DROP CONSTRAINT pk_transfer_copied;
ALTER TABLE transfer_copied ADD CONSTRAINT pk_transfer_copied PRIMARY KEY USING INDEX uq_transfer_copied_id;
ALTER TABLE transfer_copied ALTER COLUMN message_id DROP NOT NULL;
--rollback ALTER TABLE transfer_copied DROP CONSTRAINT pk_transfer_copied;
--rollback DELETE FROM transfer_copied WHERE message_id IS NULL;
--rollback ALTER TABLE transfer_copied ALTER COLUMN message_id SET NOT NULL;
--rollback ALTER TABLE transfer_copied ADD CONSTRAINT pk_transfer_copied PRIMARY KEY (run_id, message_id);

--changeset rahdar:feature-transfer-0002-copied-ref-index runInTransaction:false
CREATE UNIQUE INDEX CONCURRENTLY uq_transfer_copied_ref ON transfer_copied (run_id, (COALESCE(message_ref, message_id::text)));
--rollback DROP INDEX CONCURRENTLY IF EXISTS uq_transfer_copied_ref;
