--liquibase formatted sql

-- What an account prefers of the console, one row per preference. Expand only: a new table.

--changeset rahdar:kernel-preferences-0001-user-preference splitStatements:true
CREATE TABLE user_preference (
    updated_at timestamp with time zone NOT NULL DEFAULT now(),
    key text NOT NULL,
    value text NOT NULL,
    user_id uuid NOT NULL,
    CONSTRAINT pk_user_preference PRIMARY KEY (user_id, key),
    CONSTRAINT fk_user_preference_user FOREIGN KEY (user_id) REFERENCES app_user (id) ON DELETE CASCADE,
    CONSTRAINT ck_user_preference_key CHECK (char_length(key) BETWEEN 1 AND 200),
    CONSTRAINT ck_user_preference_value CHECK (char_length(value) <= 8000)
)
WITH (fillfactor = 85, autovacuum_vacuum_scale_factor = 0.05);
--rollback DROP TABLE user_preference;
