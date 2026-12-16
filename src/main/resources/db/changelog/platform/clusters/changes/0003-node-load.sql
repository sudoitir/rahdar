--liquibase formatted sql

--changeset rahdar:platform-clusters-0003-node-load
-- Expand: two nullable columns, so the previous release keeps running on the new schema.
ALTER TABLE broker_node ADD COLUMN load jsonb;
ALTER TABLE broker_node ADD COLUMN load_observed_at timestamp with time zone;

COMMENT ON COLUMN broker_node.load IS 'The numeric node measures (memory, store, temporary store: used and limit) the last scrape read from the node, by attribute name. Kept when the node stops answering, so every replica reads the same last known load.';
COMMENT ON COLUMN broker_node.load_observed_at IS 'When load was read.';
--rollback ALTER TABLE broker_node DROP COLUMN load_observed_at;
--rollback ALTER TABLE broker_node DROP COLUMN load;
