--liquibase formatted sql

--changeset rahdar:platform-clusters-0004-drop-broker-node-cluster-index runInTransaction:false
-- uq_broker_node_cluster_name begins with the same column and serves the same reads.
DROP INDEX CONCURRENTLY IF EXISTS ix_broker_node_cluster;
--rollback CREATE INDEX CONCURRENTLY IF NOT EXISTS ix_broker_node_cluster ON broker_node (cluster_id);
