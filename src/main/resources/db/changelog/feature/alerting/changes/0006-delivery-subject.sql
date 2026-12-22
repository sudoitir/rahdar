--liquibase formatted sql

--changeset rahdar:feature-alerting-0006-delivery-subject
--comment: What a notice is about. One that waits holds back the later ones about the same, so an end never overtakes its start.
ALTER TABLE alert_delivery ADD COLUMN subject_id uuid;
--rollback ALTER TABLE alert_delivery DROP COLUMN subject_id;
