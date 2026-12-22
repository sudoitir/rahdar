--liquibase formatted sql

--changeset rahdar:platform-scrape-0003-metric-recent splitStatements:true
CREATE TABLE metric_recent (
    ts timestamp with time zone NOT NULL,
    value double precision NOT NULL,
    series_id bigint NOT NULL,
    slot smallint NOT NULL,
    CONSTRAINT pk_metric_recent PRIMARY KEY (series_id, ts, slot)
)
PARTITION BY LIST (slot);

CREATE TABLE metric_recent_0 PARTITION OF metric_recent FOR VALUES IN (0)
    WITH (fillfactor='100', autovacuum_vacuum_insert_scale_factor='0', autovacuum_vacuum_insert_threshold='100000');
CREATE TABLE metric_recent_1 PARTITION OF metric_recent FOR VALUES IN (1)
    WITH (fillfactor='100', autovacuum_vacuum_insert_scale_factor='0', autovacuum_vacuum_insert_threshold='100000');
CREATE TABLE metric_recent_2 PARTITION OF metric_recent FOR VALUES IN (2)
    WITH (fillfactor='100', autovacuum_vacuum_insert_scale_factor='0', autovacuum_vacuum_insert_threshold='100000');
CREATE TABLE metric_recent_3 PARTITION OF metric_recent FOR VALUES IN (3)
    WITH (fillfactor='100', autovacuum_vacuum_insert_scale_factor='0', autovacuum_vacuum_insert_threshold='100000');

CREATE INDEX ix_metric_recent_ts_brin ON metric_recent USING brin (ts);

COMMENT ON TABLE metric_recent IS 'The samples of the hours that are not packed yet, one row each. The slot is the hour since the epoch modulo four: a slot is emptied whole once its hour is packed into metric_chunk and no reader needs it.';
--rollback DROP TABLE IF EXISTS metric_recent CASCADE;
