--liquibase formatted sql

--changeset rahdar:feature-requests-0003-access-request-team-index runInTransaction:false
CREATE INDEX CONCURRENTLY ix_resource_request_team ON resource_request (team_id);

--rollback DROP INDEX CONCURRENTLY ix_resource_request_team;
