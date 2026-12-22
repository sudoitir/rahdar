--liquibase formatted sql

--changeset rahdar:feature-alerting-0003-history-outlives-its-rule
--comment: Deleting a rule deleted what it had fired, and what was still to be sent of it. The id stays as a record.
ALTER TABLE alert_firing DROP CONSTRAINT fk_alert_firing_rule;
ALTER TABLE alert_delivery DROP CONSTRAINT fk_alert_delivery_rule;
--rollback DELETE FROM alert_firing f WHERE NOT EXISTS (SELECT 1 FROM alert_rule r WHERE r.id = f.rule_id); DELETE FROM alert_delivery d WHERE d.rule_id IS NOT NULL AND NOT EXISTS (SELECT 1 FROM alert_rule r WHERE r.id = d.rule_id); ALTER TABLE alert_firing ADD CONSTRAINT fk_alert_firing_rule FOREIGN KEY (rule_id) REFERENCES alert_rule(id) ON DELETE CASCADE; ALTER TABLE alert_delivery ADD CONSTRAINT fk_alert_delivery_rule FOREIGN KEY (rule_id) REFERENCES alert_rule(id) ON DELETE CASCADE;
