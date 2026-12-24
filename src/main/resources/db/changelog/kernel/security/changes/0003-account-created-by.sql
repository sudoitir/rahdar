--liquibase formatted sql

-- Who created a service account (provider_id '#service'), so that they may not approve what it asks for. Null for people.

--changeset rahdar:kernel-security-0003-account-created-by
ALTER TABLE app_user ADD COLUMN created_by uuid;

--rollback ALTER TABLE app_user DROP COLUMN created_by;
