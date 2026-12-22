--liquibase formatted sql

--changeset rahdar:platform-clusters-0006-feature-check
-- Expand: one nullable column, so the previous release keeps running on the new schema.
ALTER TABLE cluster_feature_ledger ADD COLUMN checked_at timestamp with time zone;

COMMENT ON COLUMN cluster_feature_ledger.checked_at IS 'When someone last asked for a new check of the cluster. Every replica reads it, so repeated requests ask the brokers once.';
--rollback ALTER TABLE cluster_feature_ledger DROP COLUMN checked_at;
