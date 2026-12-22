--liquibase formatted sql

-- The operation an event is part of, so an operation's page can show what it did and how each part ended. No index: the
-- events of one operation are read inside the time it ran, which ix_audit_event_ts already bounds.

--changeset rahdar:kernel-audit-0002-audit-event-operation
ALTER TABLE audit_event ADD COLUMN operation_id uuid;
--rollback ALTER TABLE audit_event DROP COLUMN operation_id;
