--liquibase formatted sql

-- Everyone who was shown a secret of the token, when it was created or rotated. Whoever knows a service account's
-- secret may not approve what the account asks for. Null for tokens of earlier releases, which only their owner saw.

--changeset rahdar:feature-apitokens-0002-token-shown-to
ALTER TABLE api_token ADD COLUMN shown_to uuid[];

--rollback ALTER TABLE api_token DROP COLUMN shown_to;
