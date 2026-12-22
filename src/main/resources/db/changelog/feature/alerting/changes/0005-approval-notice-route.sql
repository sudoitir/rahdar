--liquibase formatted sql

--changeset rahdar:feature-alerting-0005-approval-notice-route splitStatements:true
--comment: What a notification channel is told about approval requests. One row for each channel, so none is told twice.
-- The limits are ids and not foreign keys: a route to one cluster must not become a route to all when it is deleted.
-- stands_aside_for is a plugin that tells the channel itself while it decides; handed_over marks a route that came from
-- it and that nobody changed here, and settled that the plugin was disabled since, so the route has started.
CREATE TABLE approval_notice_route (
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_by text NOT NULL,
    content text NOT NULL,
    stands_aside_for text,
    events text[] NOT NULL,
    environment_ids uuid[] NOT NULL,
    cluster_ids uuid[] NOT NULL,
    channel_id uuid NOT NULL,
    handed_over boolean DEFAULT false NOT NULL,
    settled boolean DEFAULT false NOT NULL,
    CONSTRAINT ck_approval_notice_route_content CHECK (content IN ('SUMMARY', 'MINIMAL')),
    CONSTRAINT ck_approval_notice_route_events CHECK (cardinality(events) > 0 AND events <@ ARRAY['REQUESTED', 'APPROVED', 'REJECTED', 'CANCELLED', 'EXPIRED', 'SUCCEEDED', 'FAILED', 'REFUSED', 'OUTCOME_UNKNOWN']),
    CONSTRAINT ck_approval_notice_route_handed_over CHECK (NOT handed_over OR stands_aside_for IS NOT NULL),
    CONSTRAINT ck_approval_notice_route_settled CHECK (NOT settled OR handed_over)
);

ALTER TABLE ONLY approval_notice_route
    ADD CONSTRAINT pk_approval_notice_route PRIMARY KEY (channel_id);

ALTER TABLE ONLY approval_notice_route
    ADD CONSTRAINT fk_approval_notice_route_channel FOREIGN KEY (channel_id) REFERENCES notification_channel(id) ON DELETE CASCADE;
--rollback DROP TABLE IF EXISTS approval_notice_route;
