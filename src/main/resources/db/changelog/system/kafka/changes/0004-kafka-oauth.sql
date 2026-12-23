--liquibase formatted sql

-- The OAuth client a Kafka cluster's account signs in as for OAUTHBEARER tokens. All are nullable: a cluster registered
-- with a token, a password or no account has none of them. The secret is not the cluster's DATA credential, because a
-- release that does not know these columns would send that to the brokers as the token.

--changeset rahdar:system-kafka-0004-kafka-oauth
ALTER TABLE kafka_connection ADD COLUMN oauth_token_url text;
ALTER TABLE kafka_connection ADD COLUMN oauth_client_id text;
ALTER TABLE kafka_connection ADD COLUMN oauth_secret bytea;
ALTER TABLE kafka_connection ADD COLUMN oauth_scope text;

COMMENT ON COLUMN kafka_connection.oauth_token_url IS 'The OAuth 2.0 token endpoint (http or https, never an account in it) where the client signs in with the client credentials grant, or null when the account is not an OAuth client. It is checked against the endpoint policy when it is registered and before every call.';
COMMENT ON COLUMN kafka_connection.oauth_client_id IS 'The OAuth client id, or null when the account is not an OAuth client.';
COMMENT ON COLUMN kafka_connection.oauth_secret IS 'The vault envelope of the OAuth client secret. Never returned or logged.';
COMMENT ON COLUMN kafka_connection.oauth_scope IS 'The scope asked for at the token endpoint, or null to let the endpoint decide.';

--rollback ALTER TABLE kafka_connection DROP COLUMN IF EXISTS oauth_scope;
--rollback ALTER TABLE kafka_connection DROP COLUMN IF EXISTS oauth_secret;
--rollback ALTER TABLE kafka_connection DROP COLUMN IF EXISTS oauth_client_id;
--rollback ALTER TABLE kafka_connection DROP COLUMN IF EXISTS oauth_token_url;
