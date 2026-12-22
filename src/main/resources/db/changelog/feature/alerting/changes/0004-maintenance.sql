--liquibase formatted sql

--changeset rahdar:feature-alerting-0004-maintenance
--comment: Planned work on a cluster, during which its alerts are recorded and not sent. held_since marks such an alert.
ALTER TABLE alert_firing ADD COLUMN held_since timestamp with time zone;

CREATE TABLE alert_maintenance (
    starts_at timestamp with time zone NOT NULL,
    ends_at timestamp with time zone NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    subscription_pattern text,
    reason text NOT NULL,
    created_by text NOT NULL,
    id uuid DEFAULT uuidv7() NOT NULL,
    cluster_id uuid NOT NULL,
    CONSTRAINT pk_alert_maintenance PRIMARY KEY (id),
    CONSTRAINT ck_alert_maintenance_time CHECK (ends_at > starts_at),
    CONSTRAINT fk_alert_maintenance_cluster FOREIGN KEY (cluster_id) REFERENCES cluster(id) ON DELETE CASCADE
);
CREATE INDEX ix_alert_maintenance_cluster ON alert_maintenance USING btree (cluster_id, ends_at);
--rollback DROP TABLE alert_maintenance; ALTER TABLE alert_firing DROP COLUMN held_since;
