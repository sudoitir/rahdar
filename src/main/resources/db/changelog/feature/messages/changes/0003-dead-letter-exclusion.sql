--liquibase formatted sql

-- A topic an operator keeps out of the dead-letter list although its name matches a rule or a broker declares it
-- (ADR-0273). Expand only: the previous release ignores the table.

--changeset rahdar:feature-messages-0003-dead-letter-exclusion
CREATE TABLE dead_letter_exclusion (
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    topic text NOT NULL,
    created_by text NOT NULL,
    cluster_id uuid NOT NULL,
    CONSTRAINT pk_dead_letter_exclusion PRIMARY KEY (cluster_id, topic),
    CONSTRAINT fk_dead_letter_exclusion_cluster FOREIGN KEY (cluster_id) REFERENCES cluster(id) ON DELETE CASCADE
);

COMMENT ON TABLE dead_letter_exclusion IS 'Topics an operator keeps out of a cluster''s dead-letter list.';
COMMENT ON COLUMN dead_letter_exclusion.topic IS 'The topic''s canonical id, such as kafka.topic/audit.deadletter.';

--rollback DROP TABLE dead_letter_exclusion;
