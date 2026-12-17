--liquibase formatted sql

-- A message id is an opaque string (ActiveMQ Classic ids are not numbers). Expand only: transfer_copied gains
-- message_ref, the id as text. message_id stays the key: the code writes the number when the id is one, else a 64-bit
-- hash of it, and always writes message_ref, which a read prefers. The previous release keeps inserting message_id
-- alone and is unaffected. A later release makes (run_id, message_ref) the key and drops message_id.

--changeset rahdar:feature-transfer-0002-copied-message-ref
ALTER TABLE transfer_copied ADD COLUMN message_ref text;
--rollback ALTER TABLE transfer_copied DROP COLUMN message_ref;

--changeset rahdar:feature-transfer-0002-copied-message-ref-index runInTransaction:false
CREATE UNIQUE INDEX CONCURRENTLY IF NOT EXISTS uq_transfer_copied_ref ON transfer_copied (run_id, message_ref) WHERE message_ref IS NOT NULL;
--rollback DROP INDEX CONCURRENTLY IF EXISTS uq_transfer_copied_ref;
