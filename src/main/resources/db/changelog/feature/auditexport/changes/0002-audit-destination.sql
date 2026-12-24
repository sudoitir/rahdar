--liquibase formatted sql

-- Where the audit chain is sent (ADR-0307).
--
-- cursor_seq is the last entry the destination has. skip_seq is an entry somebody decided to leave out: a GAP is sent in its
-- place. Its position in the trail, its failures and when it is tried again are its row in audit_receiver,
-- feature:auditexport:<id>. Whoever sends holds the lease; when that instance is gone, another one takes over at
-- lease_until.
--
-- settings has nothing secret in it. sealed holds the secrets together, bound to the id, and secret_names says which there
-- are, so nobody has to open it to know.

--changeset rahdar:feature-auditexport-0002-audit-destination splitStatements:true
CREATE TABLE audit_destination (
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    lease_until timestamp with time zone,
    cursor_seq bigint NOT NULL,
    skip_seq bigint,
    kind text NOT NULL,
    name text NOT NULL,
    lease_owner text,
    secret_names text[] DEFAULT '{}' NOT NULL,
    settings jsonb NOT NULL,
    sealed bytea,
    id uuid DEFAULT uuidv7() NOT NULL,
    enabled boolean DEFAULT true NOT NULL,
    CONSTRAINT pk_audit_destination PRIMARY KEY (id),
    CONSTRAINT uq_audit_destination_name UNIQUE (name),
    CONSTRAINT ck_audit_destination_kind CHECK (kind IN ('SYSLOG', 'WEBHOOK', 'SPLUNK_HEC', 'ELASTIC'))
)
WITH (fillfactor='50', autovacuum_vacuum_scale_factor='0.0', autovacuum_vacuum_threshold='50');
--rollback DROP TABLE audit_destination;
