--liquibase formatted sql

--changeset rahdar:system-activemq-0002-activemq-health splitStatements:true
CREATE TABLE activemq_health (
    evaluated_at timestamp with time zone NOT NULL,
    level text NOT NULL,
    split_brain text NOT NULL,
    serving jsonb NOT NULL,
    notes jsonb NOT NULL,
    cluster_id uuid NOT NULL,
    CONSTRAINT ck_activemq_health_level CHECK ((level = ANY (ARRAY['OK'::text, 'DEGRADED'::text, 'CRITICAL'::text, 'UNKNOWN'::text]))),
    CONSTRAINT ck_activemq_health_split_brain CHECK ((split_brain = ANY (ARRAY['NONE'::text, 'SUSPECTED'::text, 'CRITICAL'::text])))
)
WITH (fillfactor='50', autovacuum_vacuum_scale_factor='0.0', autovacuum_vacuum_threshold='50');

ALTER TABLE ONLY activemq_health
    ADD CONSTRAINT pk_activemq_health PRIMARY KEY (cluster_id);

ALTER TABLE ONLY activemq_health
    ADD CONSTRAINT fk_activemq_health_cluster FOREIGN KEY (cluster_id) REFERENCES cluster(id) ON DELETE CASCADE;

COMMENT ON TABLE activemq_health IS 'The verdict the scrape last formed for an ActiveMQ Classic cluster, which every replica reads instead of asking the nodes: its level, the nodes serving, whether two nodes of the pair serve (split brain) and the notes in words. Rewritten when the verdict changes and at least every half minute.';
--rollback DROP TABLE IF EXISTS activemq_health CASCADE;
