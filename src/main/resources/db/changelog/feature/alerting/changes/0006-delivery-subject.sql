--liquibase formatted sql

--changeset rahdar:feature-alerting-0006-delivery-subject
--comment: What a notice is about. One that waits holds back the later ones about the same, so an end never overtakes its start.
ALTER TABLE alert_delivery ADD COLUMN subject_id uuid;
--rollback ALTER TABLE alert_delivery DROP COLUMN subject_id;

-- The sender takes a channel's oldest waiting delivery. Without this it reads everything the channel was ever sent.
--changeset rahdar:feature-alerting-0006-delivery-waiting-index runInTransaction:false
CREATE INDEX CONCURRENTLY ix_alert_delivery_waiting ON alert_delivery USING btree (channel_id, seq) WHERE (state = 'PENDING'::text);
--rollback DROP INDEX CONCURRENTLY IF EXISTS ix_alert_delivery_waiting;

-- For each it asks whether an older one about the same still waits. Without this it reads all the rule ever sent.
--changeset rahdar:feature-alerting-0006-delivery-about-index runInTransaction:false
CREATE INDEX CONCURRENTLY ix_alert_delivery_about ON alert_delivery USING btree (channel_id, COALESCE(subject_id, rule_id), seq) WHERE (state = 'PENDING'::text);
--rollback DROP INDEX CONCURRENTLY IF EXISTS ix_alert_delivery_about;
