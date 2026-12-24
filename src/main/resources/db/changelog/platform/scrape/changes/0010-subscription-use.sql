--liquibase formatted sql

-- When each subscription was last used, from its counters as they were read. Chart history cannot tell: it drops what
-- happened while nothing was read and around a counter's restart.
-- Expand only: the previous release ignores the table.

--changeset rahdar:platform-scrape-0010-subscription-use
CREATE TABLE subscription_use (
    watched_since timestamp with time zone NOT NULL,
    read_at timestamp with time zone NOT NULL,
    used_at timestamp with time zone,
    enqueued bigint,
    acknowledged bigint,
    backlog bigint,
    subscription text NOT NULL,
    cluster_id uuid NOT NULL,
    holder uuid NOT NULL,
    arrivals_counted boolean NOT NULL,
    consumers_counted boolean NOT NULL,
    CONSTRAINT pk_subscription_use PRIMARY KEY (cluster_id, subscription, holder),
    CONSTRAINT fk_subscription_use_cluster FOREIGN KEY (cluster_id) REFERENCES cluster(id) ON DELETE CASCADE
) WITH (fillfactor = 80, autovacuum_vacuum_scale_factor = 0.05);

COMMENT ON TABLE subscription_use IS 'When each subscription was last used on each node that holds it.';
COMMENT ON COLUMN subscription_use.holder IS 'The node, or one id for a pair that takes over from each other, or the cluster itself where it answers as one.';
COMMENT ON COLUMN subscription_use.used_at IS 'The last read that found a counter changed or a consumer attached; null when none has since watched_since.';
COMMENT ON COLUMN subscription_use.enqueued IS 'The counter as last recorded; null when the system did not give it.';

--rollback DROP TABLE subscription_use;
