--liquibase formatted sql

--changeset rahdar:feature-flow-0004-known-route-link-index runInTransaction:false
-- The links between clusters are few among many routes, and all of them are read to follow messages.
CREATE INDEX CONCURRENTLY IF NOT EXISTS ix_flow_known_route_link ON flow_known_route (cluster_id) WHERE native_kind IN ('SHOVEL', 'FEDERATION');
--rollback DROP INDEX CONCURRENTLY IF EXISTS ix_flow_known_route_link;
