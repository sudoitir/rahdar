--liquibase formatted sql

-- What the header check last saw on each topic a naming rule matched (ADR-0273). A disposable cache, like
-- destination_name: losing a row costs one probe. Expand only: the previous release ignores the table.

--changeset rahdar:feature-messages-0004-dead-letter-probe
CREATE TABLE dead_letter_probe (
    probed_at timestamp with time zone NOT NULL,
    topic text NOT NULL,
    ends jsonb DEFAULT '{}'::jsonb NOT NULL,
    origins jsonb DEFAULT '[]'::jsonb NOT NULL,
    cluster_id uuid NOT NULL,
    confirmed boolean DEFAULT false NOT NULL,
    CONSTRAINT pk_dead_letter_probe PRIMARY KEY (cluster_id, topic),
    CONSTRAINT fk_dead_letter_probe_cluster FOREIGN KEY (cluster_id) REFERENCES cluster(id) ON DELETE CASCADE
) WITH (fillfactor = 85, autovacuum_vacuum_scale_factor = 0.05);

COMMENT ON TABLE dead_letter_probe IS 'The last header check of each topic a naming rule matched: whether a record named an origin, and which.';
COMMENT ON COLUMN dead_letter_probe.topic IS 'The topic''s canonical id.';
COMMENT ON COLUMN dead_letter_probe.ends IS 'The end offset of each partition (as text) at the last read, so an unchanged topic is not read again.';
COMMENT ON COLUMN dead_letter_probe.origins IS 'The origin topic names seen in record headers, at most 5.';
COMMENT ON COLUMN dead_letter_probe.confirmed IS 'Whether a record ever named an origin; once true it stays true while the row lives.';

--rollback DROP TABLE dead_letter_probe;
