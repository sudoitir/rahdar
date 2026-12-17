--liquibase formatted sql

-- Where a Kafka cluster's Kafka Connect REST API is, and the credential it asks for. Both are optional, so the
-- columns are nullable and a release that does not know them keeps reading and writing the table as before.

--changeset rahdar:system-kafka-0003-kafka-connect-endpoint
ALTER TABLE kafka_connection ADD COLUMN connect_url text;
ALTER TABLE kafka_connection ADD COLUMN connect_secret bytea;

COMMENT ON COLUMN kafka_connection.connect_url IS 'The base URL of the Kafka Connect REST API that belongs to this cluster (http or https, never an account in it), or null when the cluster has none registered. It is checked against the endpoint policy when it is registered and on every connect.';
COMMENT ON COLUMN kafka_connection.connect_secret IS 'The vault envelope of the Kafka Connect credential as user:password. Never returned or logged. Null when the Connect API takes no credential.';

--rollback ALTER TABLE kafka_connection DROP COLUMN IF EXISTS connect_secret;
--rollback ALTER TABLE kafka_connection DROP COLUMN IF EXISTS connect_url;
