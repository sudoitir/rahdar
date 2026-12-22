--liquibase formatted sql

--changeset rahdar:feature-alerting-0002-alert-answers
--comment: Who has an alert, why it was closed, and what people wrote on it. A firing keeps the name of its rule.
ALTER TABLE alert_firing ADD COLUMN acknowledged_at timestamp with time zone;
ALTER TABLE alert_firing ADD COLUMN acknowledged_by text;
ALTER TABLE alert_firing ADD COLUMN rule_name text;
ALTER TABLE alert_firing ADD COLUMN closed_because text;
ALTER TABLE alert_rule ADD COLUMN runbook_url text;

CREATE TABLE alert_note (
    ts timestamp with time zone DEFAULT now() NOT NULL,
    id bigint GENERATED ALWAYS AS IDENTITY,
    firing_seq bigint NOT NULL,
    kind text NOT NULL,
    author text NOT NULL,
    body text,
    CONSTRAINT pk_alert_note PRIMARY KEY (id),
    CONSTRAINT ck_alert_note_kind CHECK (kind IN ('NOTE', 'ACKNOWLEDGED', 'RELEASED')),
    CONSTRAINT fk_alert_note_firing FOREIGN KEY (firing_seq) REFERENCES alert_firing(seq) ON DELETE CASCADE
);
CREATE INDEX ix_alert_note_firing ON alert_note USING btree (firing_seq, id);
--rollback DROP TABLE alert_note; ALTER TABLE alert_rule DROP COLUMN runbook_url; ALTER TABLE alert_firing DROP COLUMN closed_because, DROP COLUMN rule_name, DROP COLUMN acknowledged_by, DROP COLUMN acknowledged_at;
