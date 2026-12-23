--liquibase formatted sql

--changeset rahdar:platform-clusters-0007-list-gaps
-- Expand: one nullable column, so the previous release keeps running on the new schema. Its upsert names its own columns,
-- so it neither reads nor clears this one.
ALTER TABLE cluster_feature_ledger ADD COLUMN list_gaps jsonb;

COMMENT ON COLUMN cluster_feature_ledger.list_gaps IS 'What the brokers leave out of which lists for the connection''s account, and a digest of that account as in cluster_feature_refusal: under another account it says nothing. NULL until the owning replica first asked.';
--rollback ALTER TABLE cluster_feature_ledger DROP COLUMN list_gaps;
