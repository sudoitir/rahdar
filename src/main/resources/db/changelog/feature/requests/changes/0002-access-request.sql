--liquibase formatted sql

-- Requests for access to a topic or queue that is there already, for a team. Expand only: the previous release reads
-- none of the columns, and an answer it gives to such a request gives no access.

--changeset rahdar:feature-requests-0002-access-request
ALTER TABLE resource_request
    ADD COLUMN team_id uuid,
    ADD COLUMN access boolean DEFAULT false NOT NULL;

COMMENT ON COLUMN resource_request.team_id IS 'The team the access is asked for; null once it is deleted, and for a request to create.';

--rollback ALTER TABLE resource_request DROP COLUMN team_id, DROP COLUMN access;

--changeset rahdar:feature-requests-0002-access-request-team-key
ALTER TABLE resource_request
    ADD CONSTRAINT fk_resource_request_team FOREIGN KEY (team_id) REFERENCES team(id) ON DELETE SET NULL NOT VALID;

--rollback ALTER TABLE resource_request DROP CONSTRAINT fk_resource_request_team;

--changeset rahdar:feature-requests-0002-access-request-team-key-valid
ALTER TABLE resource_request VALIDATE CONSTRAINT fk_resource_request_team;

--rollback SELECT 1;
