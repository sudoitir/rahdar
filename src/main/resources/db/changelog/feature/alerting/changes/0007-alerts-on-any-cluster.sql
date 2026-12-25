--liquibase formatted sql

--changeset rahdar:feature-alerting-0007-alerts-on-any-cluster
--comment: An alert may be about a cluster that is no row of cluster. AlertHistoryStore deletes what a deleted one leaves.
ALTER TABLE alert_rule DROP CONSTRAINT fk_alert_rule_cluster;
ALTER TABLE alert_firing DROP CONSTRAINT fk_alert_firing_cluster;
ALTER TABLE alert_rule_seed DROP CONSTRAINT fk_alert_rule_seed_cluster;
ALTER TABLE alert_maintenance DROP CONSTRAINT fk_alert_maintenance_cluster;
--rollback DELETE FROM alert_rule r WHERE r.cluster_id IS NOT NULL AND NOT EXISTS (SELECT 1 FROM cluster c WHERE c.id = r.cluster_id); DELETE FROM alert_firing f WHERE f.cluster_id IS NOT NULL AND NOT EXISTS (SELECT 1 FROM cluster c WHERE c.id = f.cluster_id); DELETE FROM alert_rule_seed s WHERE NOT EXISTS (SELECT 1 FROM cluster c WHERE c.id = s.cluster_id); DELETE FROM alert_maintenance m WHERE NOT EXISTS (SELECT 1 FROM cluster c WHERE c.id = m.cluster_id); ALTER TABLE alert_rule ADD CONSTRAINT fk_alert_rule_cluster FOREIGN KEY (cluster_id) REFERENCES cluster(id) ON DELETE CASCADE; ALTER TABLE alert_firing ADD CONSTRAINT fk_alert_firing_cluster FOREIGN KEY (cluster_id) REFERENCES cluster(id) ON DELETE CASCADE; ALTER TABLE alert_rule_seed ADD CONSTRAINT fk_alert_rule_seed_cluster FOREIGN KEY (cluster_id) REFERENCES cluster(id) ON DELETE CASCADE; ALTER TABLE alert_maintenance ADD CONSTRAINT fk_alert_maintenance_cluster FOREIGN KEY (cluster_id) REFERENCES cluster(id) ON DELETE CASCADE;

--changeset rahdar:feature-alerting-0007-open-kinds
--comment: The conditions and the kinds of delivery are checked by the code that knows them, so that one more needs no schema change.
ALTER TABLE alert_rule DROP CONSTRAINT ck_alert_rule_state_condition;
ALTER TABLE alert_delivery DROP CONSTRAINT ck_alert_delivery_kind;
--rollback DELETE FROM alert_rule WHERE state_condition IS NOT NULL AND state_condition <> ALL (ARRAY['SPLIT_BRAIN', 'NODE_DOWN', 'REPLICATION_BEHIND', 'CLUSTER_DEGRADED', 'CLOCK_SKEW', 'CONFIG_DRIFT', 'SETUP_RISK', 'STORAGE_QUOTA', 'STORAGE_HEALTH', 'AUDIT_DELIVERY']); DELETE FROM alert_delivery WHERE kind <> ALL (ARRAY['alert', 'notice']); ALTER TABLE alert_rule ADD CONSTRAINT ck_alert_rule_state_condition CHECK (((state_condition IS NULL) OR (state_condition = ANY (ARRAY['SPLIT_BRAIN'::text, 'NODE_DOWN'::text, 'REPLICATION_BEHIND'::text, 'CLUSTER_DEGRADED'::text, 'CLOCK_SKEW'::text, 'CONFIG_DRIFT'::text, 'SETUP_RISK'::text, 'STORAGE_QUOTA'::text, 'STORAGE_HEALTH'::text, 'AUDIT_DELIVERY'::text])))); ALTER TABLE alert_delivery ADD CONSTRAINT ck_alert_delivery_kind CHECK ((kind = ANY (ARRAY['alert'::text, 'notice'::text])));
