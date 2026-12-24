--liquibase formatted sql

--changeset rahdar:feature-flow-0003-known-client-application-index runInTransaction:false
-- The other clusters one application uses, asked while following messages through the estate.
CREATE INDEX CONCURRENTLY IF NOT EXISTS ix_flow_known_client_application ON flow_known_client (application, cluster_id);
--rollback DROP INDEX CONCURRENTLY IF EXISTS ix_flow_known_client_application;
