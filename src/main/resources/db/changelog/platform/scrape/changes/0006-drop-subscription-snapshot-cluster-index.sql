--liquibase formatted sql

--changeset rahdar:platform-scrape-0006-drop-subscription-snapshot-cluster-index runInTransaction:false
-- ix_subscription_snapshot_destination begins with the same column and serves the same reads.
DROP INDEX CONCURRENTLY IF EXISTS ix_subscription_snapshot_cluster;
--rollback CREATE INDEX CONCURRENTLY IF NOT EXISTS ix_subscription_snapshot_cluster ON subscription_snapshot (cluster_id);
