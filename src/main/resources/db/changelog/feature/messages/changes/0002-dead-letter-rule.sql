--liquibase formatted sql

-- A cluster's naming rules for dead-letter topics (ADR-0273): a custom rule with its pattern, or an override row that
-- switches one of the built-in rules (kept in code) on or off. A built-in without a row is on. Expand only: the
-- previous release ignores the table.

--changeset rahdar:feature-messages-0002-dead-letter-rule
CREATE TABLE dead_letter_rule (
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    pattern text,
    builtin_key text,
    created_by text NOT NULL,
    id uuid DEFAULT uuidv7() NOT NULL,
    cluster_id uuid NOT NULL,
    enabled boolean DEFAULT true NOT NULL,
    CONSTRAINT pk_dead_letter_rule PRIMARY KEY (id),
    CONSTRAINT ck_dead_letter_rule_kind CHECK ((pattern IS NULL) <> (builtin_key IS NULL)),
    CONSTRAINT fk_dead_letter_rule_cluster FOREIGN KEY (cluster_id) REFERENCES cluster(id) ON DELETE CASCADE
);

CREATE UNIQUE INDEX ux_dead_letter_rule_builtin ON dead_letter_rule (cluster_id, builtin_key) WHERE builtin_key IS NOT NULL;
CREATE UNIQUE INDEX ux_dead_letter_rule_pattern ON dead_letter_rule (cluster_id, lower(pattern)) WHERE pattern IS NOT NULL;
CREATE INDEX ix_dead_letter_rule_cluster ON dead_letter_rule (cluster_id);

COMMENT ON TABLE dead_letter_rule IS 'A cluster''s naming rules for dead-letter topics: its own rules, and the switches it set on the built-in ones.';
COMMENT ON COLUMN dead_letter_rule.pattern IS 'A custom rule''s pattern, such as {origin}.failed; null for a built-in''s override row.';
COMMENT ON COLUMN dead_letter_rule.builtin_key IS 'The key of the built-in rule this row switches; null for a custom rule.';
COMMENT ON COLUMN dead_letter_rule.enabled IS 'Whether the rule is used. A built-in with no row is on.';
COMMENT ON COLUMN dead_letter_rule.created_by IS 'Who added the rule or first switched the built-in.';

--rollback DROP TABLE dead_letter_rule;
