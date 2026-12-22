--liquibase formatted sql

-- How to put back what an operation changed: the type and the input of the operation that does, and what it leaves out.

--changeset rahdar:kernel-approval-0004-operation-way-back splitStatements:true
ALTER TABLE operation_run ADD COLUMN way_back jsonb;
--rollback ALTER TABLE operation_run DROP COLUMN IF EXISTS way_back;
