--liquibase formatted sql

-- What a hosted Kafka service wants to know beside an OAuth client's token, such as its logical cluster. Nullable: most
-- brokers need none, and a client registered before this has none.

--changeset rahdar:system-kafka-0005-kafka-oauth-extensions
ALTER TABLE kafka_connection ADD COLUMN oauth_extensions jsonb;

COMMENT ON COLUMN kafka_connection.oauth_extensions IS 'The SASL extensions (RFC 7628) sent to the brokers beside the OAuth client''s token, as an object of names and values, or null for none. Not secret.';

--rollback ALTER TABLE kafka_connection DROP COLUMN IF EXISTS oauth_extensions;
