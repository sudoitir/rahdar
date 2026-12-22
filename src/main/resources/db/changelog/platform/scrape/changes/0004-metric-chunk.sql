--liquibase formatted sql

--changeset rahdar:platform-scrape-0004-metric-chunk splitStatements:true
CREATE TABLE metric_chunk (
    hour timestamp with time zone NOT NULL,
    series_id bigint NOT NULL,
    average real NOT NULL,
    peak real NOT NULL,
    growth real NOT NULL,
    offsets integer[] COMPRESSION lz4 NOT NULL,
    samples double precision[] COMPRESSION lz4 NOT NULL,
    CONSTRAINT pk_metric_chunk PRIMARY KEY (series_id, hour)
)
PARTITION BY RANGE (hour);

CREATE TABLE metric_packing (
    packed_until timestamp with time zone NOT NULL,
    one boolean DEFAULT true NOT NULL,
    CONSTRAINT pk_metric_packing PRIMARY KEY (one),
    CONSTRAINT ck_metric_packing_one CHECK (one)
);

INSERT INTO metric_packing (packed_until) VALUES (date_trunc('hour', now()));

COMMENT ON TABLE metric_chunk IS 'One hour of one series in one row: how many milliseconds into the hour each sample was taken, and its value, in order. Beside them their average, their peak and how much the value grew in the hour, which for a counter is what it counted.';
COMMENT ON TABLE metric_packing IS 'A single row: the end of the last hour that is packed. A sample before it is read from metric_chunk, one after it from metric_recent, so none is missed or counted twice.';
--rollback DROP TABLE IF EXISTS metric_chunk CASCADE;
--rollback DROP TABLE IF EXISTS metric_packing CASCADE;
