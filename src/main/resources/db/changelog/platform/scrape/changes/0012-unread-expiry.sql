--liquibase formatted sql

-- Which subscriptions of a log lose messages to its retention before they are read. Expand only: the previous release
-- ignores the tables.

--changeset rahdar:platform-scrape-0012-unread-expiry
CREATE TABLE unread_expiry (
    lost_since timestamp with time zone,
    lost bigint NOT NULL,
    expiring bigint NOT NULL,
    notice_seconds bigint NOT NULL,
    retention_seconds bigint NOT NULL,
    subscription text NOT NULL,
    destination text NOT NULL,
    subscription_id text NOT NULL,
    cluster_id uuid NOT NULL,
    CONSTRAINT pk_unread_expiry PRIMARY KEY (cluster_id, subscription_id),
    CONSTRAINT fk_unread_expiry_cluster FOREIGN KEY (cluster_id) REFERENCES cluster(id) ON DELETE CASCADE
);

CREATE TABLE unread_expiry_read (
    read_at timestamp with time zone NOT NULL,
    cluster_id uuid NOT NULL,
    not_asked integer NOT NULL,
    CONSTRAINT pk_unread_expiry_read PRIMARY KEY (cluster_id),
    CONSTRAINT fk_unread_expiry_read_cluster FOREIGN KEY (cluster_id) REFERENCES cluster(id) ON DELETE CASCADE
);

COMMENT ON TABLE unread_expiry IS 'The subscriptions that lost unread messages to retention, or are about to, as of the cluster''s last read.';
COMMENT ON COLUMN unread_expiry.lost_since IS 'The first read that found some lost; null while none is.';
COMMENT ON COLUMN unread_expiry.expiring IS 'Unread messages that retention deletes within notice_seconds of the read.';
COMMENT ON TABLE unread_expiry_read IS 'When each cluster was last asked, and how many subscriptions that were behind got no answer.';

--rollback DROP TABLE unread_expiry; DROP TABLE unread_expiry_read;
