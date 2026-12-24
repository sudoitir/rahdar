--liquibase formatted sql

-- Which subscriptions of a log lose messages before they are read. Expand only: the previous release ignores the tables.

--changeset rahdar:platform-scrape-0012-unread-expiry
CREATE TABLE unread_expiry (
    asked_at timestamp with time zone,
    answered_at timestamp with time zone,
    lost_since timestamp with time zone,
    lost bigint DEFAULT 0 NOT NULL,
    expiring bigint DEFAULT 0 NOT NULL,
    notice_seconds bigint DEFAULT 0 NOT NULL,
    destination text NOT NULL,
    subscription_id text NOT NULL,
    cluster_id uuid NOT NULL,
    CONSTRAINT pk_unread_expiry PRIMARY KEY (cluster_id, subscription_id),
    CONSTRAINT fk_unread_expiry_cluster FOREIGN KEY (cluster_id) REFERENCES cluster(id) ON DELETE CASCADE
) WITH (fillfactor = 80, autovacuum_vacuum_scale_factor = 0.05);

CREATE TABLE unread_expiry_read (
    read_at timestamp with time zone NOT NULL,
    cluster_id uuid NOT NULL,
    CONSTRAINT pk_unread_expiry_read PRIMARY KEY (cluster_id),
    CONSTRAINT fk_unread_expiry_read_cluster FOREIGN KEY (cluster_id) REFERENCES cluster(id) ON DELETE CASCADE
);

COMMENT ON TABLE unread_expiry IS 'What each subscription of a log misses: messages deleted, or soon old enough to be, before it read them.';
COMMENT ON COLUMN unread_expiry.asked_at IS 'The last time the cluster was asked, whether or not it answered; null when it never was.';
COMMENT ON COLUMN unread_expiry.answered_at IS 'The time the figures are of; null while nothing is known.';
COMMENT ON COLUMN unread_expiry.lost_since IS 'The first answer that found some lost; null while none is.';
COMMENT ON COLUMN unread_expiry.expiring IS 'Unread messages older than their retention, or that will be within notice_seconds of the answer.';
COMMENT ON TABLE unread_expiry_read IS 'When each cluster was last gone through.';

--rollback DROP TABLE unread_expiry; DROP TABLE unread_expiry_read;
