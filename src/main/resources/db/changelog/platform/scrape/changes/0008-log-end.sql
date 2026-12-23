--liquibase formatted sql

-- When each topic last got a message. A topic nobody reads has no subscription, and so no samples that would say it.
-- Expand only: the previous release ignores the table.

--changeset rahdar:platform-scrape-0008-log-end
CREATE TABLE log_end (
    watched_since timestamp with time zone NOT NULL,
    read_at timestamp with time zone NOT NULL,
    listed_at timestamp with time zone NOT NULL,
    moved_at timestamp with time zone,
    ends bigint[] NOT NULL,
    topic text NOT NULL,
    topic_id text,
    cluster_id uuid NOT NULL,
    CONSTRAINT pk_log_end PRIMARY KEY (cluster_id, topic),
    CONSTRAINT fk_log_end_cluster FOREIGN KEY (cluster_id) REFERENCES cluster(id) ON DELETE CASCADE
) WITH (fillfactor = 80, autovacuum_vacuum_scale_factor = 0.05);

COMMENT ON TABLE log_end IS 'The end of each topic''s log as it was last read, and when it was last seen to move.';
COMMENT ON COLUMN log_end.watched_since IS 'The first read of this topic, or of the one that took its name.';
COMMENT ON COLUMN log_end.read_at IS 'The start of the last read in which every partition answered: nothing is known of the time after it.';
COMMENT ON COLUMN log_end.listed_at IS 'When the cluster last listed the topic, whether or not its partitions answered.';
COMMENT ON COLUMN log_end.moved_at IS 'The read that found an end further on; null when none has since watched_since.';
COMMENT ON COLUMN log_end.ends IS 'The end of each partition, by its number.';
COMMENT ON COLUMN log_end.topic_id IS 'Tells a topic from a later one of the same name; null on a cluster older than topic ids.';

--rollback DROP TABLE log_end;
