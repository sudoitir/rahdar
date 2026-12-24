--liquibase formatted sql

-- What a receiver is called in an alert and in the record of a gap, when its id says nothing to a reader (ADR-0307). The
-- release before this one reads and writes the table by the names of its columns and never sees it.

--changeset rahdar:kernel-auditfeed-0003-receiver-title splitStatements:true
ALTER TABLE audit_receiver ADD COLUMN title text;

COMMENT ON TABLE audit_receiver IS 'One row for each plugin, feature of the product and audit destination that receives the trail: its position and its retry backoff.';
--rollback ALTER TABLE audit_receiver DROP COLUMN title;
