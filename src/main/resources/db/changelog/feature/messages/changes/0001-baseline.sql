--liquibase formatted sql

-- The feature/messages module's schema (ADR-0192): the final shape of its tables, written in one file.
-- Column order (non-negotiable #7), storage parameters, keys and indexes are as they are meant to be.
-- Frozen at the baseline release (ADR-0254): never edit this file; a schema change is a new changeset in changes/.

--changeset rahdar:feature-messages-0001-baseline splitStatements:true
-- An operator's statement that a topic collects the dead letters of other topics (ADR-0242). redriven_through is
-- the span re-driven so far: the offset each partition was re-driven up to, {"0":120}.
CREATE TABLE dead_letter_mapping (
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    dead_letter text NOT NULL,
    created_by text NOT NULL,
    origins jsonb NOT NULL,
    redriven_through jsonb DEFAULT '{}'::jsonb NOT NULL,
    id uuid DEFAULT uuidv7() NOT NULL,
    cluster_id uuid NOT NULL
);

ALTER TABLE ONLY dead_letter_mapping
    ADD CONSTRAINT pk_dead_letter_mapping PRIMARY KEY (id);

CREATE UNIQUE INDEX ux_dead_letter_mapping_topic ON dead_letter_mapping USING btree (cluster_id, dead_letter);

ALTER TABLE ONLY dead_letter_mapping
    ADD CONSTRAINT fk_dead_letter_mapping_cluster FOREIGN KEY (cluster_id) REFERENCES cluster(id) ON DELETE CASCADE;
--rollback DROP TABLE IF EXISTS dead_letter_mapping CASCADE;
