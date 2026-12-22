--liquibase formatted sql

-- What an operator says of a subscription nobody is attached to: how many messages may wait there (ADR-0299). Expand
-- only: the previous release ignores the table.

--changeset rahdar:platform-scrape-0007-subscription-quiet-mark
CREATE TABLE subscription_quiet_mark (
    quiet_up_to bigint NOT NULL,
    marked_at timestamp with time zone DEFAULT now() NOT NULL,
    subscription text NOT NULL,
    note text,
    marked_by text NOT NULL,
    cluster_id uuid NOT NULL,
    CONSTRAINT pk_subscription_quiet_mark PRIMARY KEY (cluster_id, subscription),
    CONSTRAINT ck_subscription_quiet_mark_quiet_up_to CHECK (quiet_up_to >= 0),
    CONSTRAINT fk_subscription_quiet_mark_cluster FOREIGN KEY (cluster_id) REFERENCES cluster(id) ON DELETE CASCADE
);

COMMENT ON TABLE subscription_quiet_mark IS 'How many messages may wait on a subscription without consumers, as an operator said.';
COMMENT ON COLUMN subscription_quiet_mark.subscription IS 'The name subscription_snapshot keeps it under: a queue''s name, or the whole path, such as %2F/orders.';
COMMENT ON COLUMN subscription_quiet_mark.quiet_up_to IS '0 means that consumers are expected.';

--rollback DROP TABLE subscription_quiet_mark;
