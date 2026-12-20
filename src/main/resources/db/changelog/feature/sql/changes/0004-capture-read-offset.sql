--liquibase formatted sql

-- Where a stream capture resumes reading: the offset of the last message it stored. Expand only: a nullable column.

--changeset rahdar:feature-sql-0004-capture-read-offset
ALTER TABLE message_capture_node ADD COLUMN read_offset bigint;
--rollback ALTER TABLE message_capture_node DROP COLUMN read_offset;
