--liquibase formatted sql

-- Where a stream capture of a whole cluster resumes reading: the offset of the last message it stored, kept on the
-- subscription because the cluster's serving node can change and the log is the same one. Expand only: a nullable
-- column.

--changeset rahdar:feature-sql-0005-subscription-read-offset
ALTER TABLE message_index_subscription ADD COLUMN read_offset bigint;
--rollback ALTER TABLE message_index_subscription DROP COLUMN read_offset;
