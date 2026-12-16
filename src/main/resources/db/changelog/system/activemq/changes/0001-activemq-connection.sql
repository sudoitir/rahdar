--liquibase formatted sql

--changeset rahdar:system-activemq-0001-activemq-connection splitStatements:true
CREATE TABLE activemq_connection (
    watch_interval_seconds integer DEFAULT 10 NOT NULL,
    cluster_id uuid NOT NULL,
    CONSTRAINT ck_activemq_connection_watch_interval CHECK ((watch_interval_seconds >= 1))
);

ALTER TABLE ONLY activemq_connection
    ADD CONSTRAINT pk_activemq_connection PRIMARY KEY (cluster_id);

ALTER TABLE ONLY activemq_connection
    ADD CONSTRAINT fk_activemq_connection_cluster FOREIGN KEY (cluster_id) REFERENCES cluster(id) ON DELETE CASCADE;

COMMENT ON TABLE activemq_connection IS 'How an ActiveMQ Classic cluster is read beyond its nodes: how often. The nodes and their OpenWire and Jolokia URLs are the cluster''s broker_node rows; the account and the TLS bundle are its broker_credential and broker_tls rows.';
--rollback DROP TABLE IF EXISTS activemq_connection CASCADE;
