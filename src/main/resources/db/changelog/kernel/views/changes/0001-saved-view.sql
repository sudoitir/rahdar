--liquibase formatted sql

-- Saved views: one row per name per owner and page. A view with neither a team nor everyone is its owner's alone, which
-- is also what a deleted team leaves behind. Expand only: a new table.

--changeset rahdar:kernel-views-0001-saved-view splitStatements:true
CREATE TABLE saved_view (
    created_at timestamp with time zone NOT NULL DEFAULT now(),
    updated_at timestamp with time zone NOT NULL DEFAULT now(),
    name text NOT NULL,
    page text NOT NULL,
    search jsonb NOT NULL DEFAULT '{}',
    tables jsonb NOT NULL DEFAULT '{}',
    id uuid NOT NULL DEFAULT uuidv7(),
    owner_id uuid NOT NULL,
    team_id uuid,
    everyone boolean NOT NULL DEFAULT false,
    CONSTRAINT pk_saved_view PRIMARY KEY (id),
    CONSTRAINT fk_saved_view_owner FOREIGN KEY (owner_id) REFERENCES app_user (id) ON DELETE CASCADE,
    CONSTRAINT fk_saved_view_team FOREIGN KEY (team_id) REFERENCES team (id) ON DELETE SET NULL,
    CONSTRAINT ck_saved_view_name CHECK (char_length(name) BETWEEN 1 AND 80),
    CONSTRAINT ck_saved_view_page CHECK (char_length(page) BETWEEN 1 AND 200),
    CONSTRAINT ck_saved_view_audience CHECK (NOT (everyone AND team_id IS NOT NULL))
)
WITH (fillfactor = 90);
CREATE UNIQUE INDEX ux_saved_view_owner_page_name ON saved_view (owner_id, page, lower(name));
CREATE INDEX ix_saved_view_team ON saved_view (team_id) WHERE team_id IS NOT NULL;
CREATE INDEX ix_saved_view_everyone ON saved_view (lower(name)) WHERE everyone;
--rollback DROP TABLE saved_view;
