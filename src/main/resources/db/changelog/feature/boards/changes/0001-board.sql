--liquibase formatted sql

-- Boards: one row per board, its panels in the order they are drawn. A board with neither a team nor everyone is its
-- owner's alone, which is also what a deleted team leaves behind. Expand only: a new table.

--changeset rahdar:feature-boards-0001-board splitStatements:true
CREATE TABLE board (
    created_at timestamp with time zone NOT NULL DEFAULT now(),
    updated_at timestamp with time zone NOT NULL DEFAULT now(),
    name text NOT NULL,
    time_range text NOT NULL,
    panels jsonb NOT NULL DEFAULT '[]',
    id uuid NOT NULL DEFAULT uuidv7(),
    owner_id uuid NOT NULL,
    team_id uuid,
    everyone boolean NOT NULL DEFAULT false,
    CONSTRAINT pk_board PRIMARY KEY (id),
    CONSTRAINT fk_board_owner FOREIGN KEY (owner_id) REFERENCES app_user (id) ON DELETE CASCADE,
    CONSTRAINT fk_board_team FOREIGN KEY (team_id) REFERENCES team (id) ON DELETE SET NULL,
    CONSTRAINT ck_board_name CHECK (char_length(name) BETWEEN 1 AND 80),
    CONSTRAINT ck_board_time_range CHECK (char_length(time_range) BETWEEN 1 AND 20),
    CONSTRAINT ck_board_audience CHECK (NOT (everyone AND team_id IS NOT NULL))
)
WITH (fillfactor = 90);
CREATE UNIQUE INDEX ux_board_owner_name ON board (owner_id, lower(name));
CREATE INDEX ix_board_team ON board (team_id) WHERE team_id IS NOT NULL;
CREATE INDEX ix_board_everyone ON board (lower(name)) WHERE everyone;
--rollback DROP TABLE board;
