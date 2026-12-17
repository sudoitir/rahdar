--liquibase formatted sql

--changeset rahdar:feature-transfer-0003-not-transferred-unknown
-- Expand: one nullable column, so the previous release keeps running on the new schema.
ALTER TABLE transfer_run ADD COLUMN not_transferred_unknown text;

COMMENT ON COLUMN transfer_run.not_transferred_unknown IS 'Set when the run ended without knowing how many selected messages are left on the source: why, and what to do about it. not_transferred then counts only what the run knows.';
--rollback ALTER TABLE transfer_run DROP COLUMN not_transferred_unknown;
