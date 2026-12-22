--liquibase formatted sql

--changeset rahdar:platform-scrape-0005-metric-day splitStatements:true
CREATE TABLE metric_day (
    day timestamp with time zone NOT NULL,
    series_id bigint NOT NULL,
    hours real[] COMPRESSION lz4 NOT NULL,
    peaks real[] COMPRESSION lz4,
    CONSTRAINT pk_metric_day PRIMARY KEY (series_id, day)
)
PARTITION BY RANGE (day);

ALTER TABLE metric_packing ADD COLUMN folded_from timestamp with time zone;
ALTER TABLE metric_packing ADD COLUMN folded_until timestamp with time zone;

COMMENT ON TABLE metric_day IS 'One day of one series in 24 values, one an hour, null where nothing was sampled: the average of a gauge with its peak, what a counter counted, and for a whole cluster the total at the end of the hour.';
COMMENT ON COLUMN metric_packing.folded_from IS 'The first day that was folded into metric_day; null until one is.';
COMMENT ON COLUMN metric_packing.folded_until IS 'The end of the last day that is folded into metric_day; null until the first one is.';
--rollback ALTER TABLE metric_packing DROP COLUMN IF EXISTS folded_from;
--rollback ALTER TABLE metric_packing DROP COLUMN IF EXISTS folded_until;
--rollback DROP TABLE IF EXISTS metric_day CASCADE;
