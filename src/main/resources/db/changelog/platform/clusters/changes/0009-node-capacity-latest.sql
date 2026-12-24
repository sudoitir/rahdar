--liquibase formatted sql

-- The day's last reading beside its worst: storage that was cleaned up is not full any more. Expand only.

--changeset rahdar:platform-clusters-0009-node-capacity-latest
ALTER TABLE node_capacity_day ADD COLUMN latest double precision;

COMMENT ON COLUMN node_capacity_day.latest IS 'The day''s last reading; null in a row written before this column.';

--rollback ALTER TABLE node_capacity_day DROP COLUMN latest;
