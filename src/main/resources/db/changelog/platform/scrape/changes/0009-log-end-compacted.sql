--liquibase formatted sql

-- A compacted topic holds state, which its readers often read without a group, so no sign of use says nothing there.
-- Expand only: the previous release ignores the column.

--changeset rahdar:platform-scrape-0009-log-end-compacted
ALTER TABLE log_end ADD COLUMN compacted boolean;

COMMENT ON COLUMN log_end.compacted IS 'Whether the topic keeps the last message of each key; null when its settings were never read.';

--rollback ALTER TABLE log_end DROP COLUMN compacted;
