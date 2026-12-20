--liquibase formatted sql

-- Saved searches: one row per name per owner, private or shared with everyone. Expand only: a new table.

--changeset rahdar:feature-sql-0002-saved-query
CREATE TABLE sql_saved_query (
    created_at timestamptz DEFAULT now() NOT NULL,
    updated_at timestamptz DEFAULT now() NOT NULL,
    name text NOT NULL,
    query text NOT NULL,
    visibility text DEFAULT 'PRIVATE' NOT NULL,
    id uuid DEFAULT uuidv7() NOT NULL,
    owner_id uuid NOT NULL,
    CONSTRAINT pk_sql_saved_query PRIMARY KEY (id),
    CONSTRAINT fk_sql_saved_query_owner FOREIGN KEY (owner_id) REFERENCES app_user (id) ON DELETE CASCADE,
    CONSTRAINT ck_sql_saved_query_visibility CHECK (visibility IN ('PRIVATE', 'SHARED')),
    CONSTRAINT ck_sql_saved_query_name CHECK (char_length(name) BETWEEN 1 AND 120),
    CONSTRAINT ck_sql_saved_query_query CHECK (char_length(query) <= 20000)
) WITH (fillfactor = 90);
CREATE UNIQUE INDEX ux_sql_saved_query_owner_name ON sql_saved_query (owner_id, lower(name));
CREATE INDEX ix_sql_saved_query_shared ON sql_saved_query (name) WHERE visibility = 'SHARED';
--rollback DROP TABLE sql_saved_query;
