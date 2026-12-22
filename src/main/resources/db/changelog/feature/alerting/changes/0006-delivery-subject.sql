--liquibase formatted sql

--changeset rahdar:feature-alerting-0006-delivery-subject
--comment: What a notice is about. One that waits holds back the later ones about the same, so an end never overtakes its start.
ALTER TABLE alert_delivery ADD COLUMN subject_id uuid;
--rollback ALTER TABLE alert_delivery DROP COLUMN subject_id;

-- The sender asks for each delivery whether an older one about the same still waits. Without this it would read the
-- channel's whole log for that.
--changeset rahdar:feature-alerting-0006-delivery-subject-index runInTransaction:false
CREATE INDEX CONCURRENTLY ix_alert_delivery_subject ON alert_delivery USING btree (subject_id, seq) WHERE (state = 'PENDING'::text AND subject_id IS NOT NULL);
--rollback DROP INDEX CONCURRENTLY IF EXISTS ix_alert_delivery_subject;
