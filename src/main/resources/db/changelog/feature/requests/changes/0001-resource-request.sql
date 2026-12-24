--liquibase formatted sql

-- Requests for topics and queues their asker may not create. Expand only: the previous release ignores the table.

--changeset rahdar:feature-requests-0001-resource-request
CREATE TABLE resource_request (
    requested_at timestamp with time zone DEFAULT now() NOT NULL,
    answered_at timestamp with time zone,
    id bigint GENERATED ALWAYS AS IDENTITY,
    resource_type text NOT NULL,
    kind text NOT NULL,
    name text NOT NULL,
    reason text NOT NULL,
    state text DEFAULT 'OPEN' NOT NULL,
    requested_by_name text NOT NULL,
    answered_by_name text,
    answer text,
    cluster_id uuid NOT NULL,
    requested_by uuid,
    CONSTRAINT pk_resource_request PRIMARY KEY (id),
    CONSTRAINT ck_resource_request_type CHECK (resource_type IN ('DESTINATION', 'SUBSCRIPTION')),
    CONSTRAINT ck_resource_request_state CHECK (state IN ('OPEN', 'DONE', 'DECLINED', 'WITHDRAWN')),
    CONSTRAINT ck_resource_request_answered CHECK ((state = 'OPEN') = (answered_at IS NULL)),
    CONSTRAINT fk_resource_request_cluster FOREIGN KEY (cluster_id) REFERENCES cluster(id) ON DELETE CASCADE,
    CONSTRAINT fk_resource_request_requested_by FOREIGN KEY (requested_by) REFERENCES app_user(id) ON DELETE SET NULL
);

CREATE UNIQUE INDEX ux_resource_request_open ON resource_request (requested_by, cluster_id, resource_type, name) WHERE state = 'OPEN';

CREATE INDEX ix_resource_request_cluster ON resource_request (cluster_id);

CREATE INDEX ix_resource_request_requested_by ON resource_request (requested_by);

CREATE INDEX ix_resource_request_answered ON resource_request (answered_at) WHERE answered_at IS NOT NULL;

COMMENT ON TABLE resource_request IS 'Who asked for which topic or queue, and what they were told. Nothing is created from it.';

--rollback DROP TABLE resource_request;
