--liquibase formatted sql

-- What people say of a destination or a subscription: what it is for, where to read more, and its tags. Expand only:
-- the previous release ignores the table.

--changeset rahdar:feature-resources-0001-resource-description
CREATE TABLE resource_description (
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    resource_type text NOT NULL,
    name text NOT NULL,
    description text,
    link text,
    tags text[] DEFAULT '{}' NOT NULL,
    updated_by text NOT NULL,
    cluster_id uuid NOT NULL,
    CONSTRAINT pk_resource_description PRIMARY KEY (cluster_id, resource_type, name),
    CONSTRAINT ck_resource_description_type CHECK (resource_type IN ('DESTINATION', 'SUBSCRIPTION')),
    CONSTRAINT fk_resource_description_cluster FOREIGN KEY (cluster_id) REFERENCES cluster(id) ON DELETE CASCADE
);

COMMENT ON TABLE resource_description IS 'What people say of a destination or a subscription. It outlives the resource, so one made again keeps it.';
COMMENT ON COLUMN resource_description.name IS 'A destination''s name, or the name subscription_snapshot keeps a subscription under.';

--rollback DROP TABLE resource_description;
