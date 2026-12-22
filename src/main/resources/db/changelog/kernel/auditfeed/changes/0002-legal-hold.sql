--liquibase formatted sql

-- Legal holds (ADR-0303). A hold keeps the audit records written within from_ts and to_ts, either of which may be open,
-- that match every filter that is set. A hold ends by getting a row in audit_legal_hold_release. Neither table is ever
-- changed, only added to. Ids, authors and times are the writer's to choose, and users and clusters are not foreign keys,
-- so holds placed elsewhere can be added as they are and outlive what they name.

--changeset rahdar:kernel-auditfeed-0002-legal-hold splitStatements:true
CREATE TABLE audit_legal_hold (
    placed_at timestamp with time zone DEFAULT now() NOT NULL,
    from_ts timestamp with time zone,
    to_ts timestamp with time zone,
    reason text NOT NULL,
    placed_by_username text NOT NULL,
    cluster_name text,
    username text,
    action text,
    target_type text,
    target_name text,
    id uuid DEFAULT uuidv7() NOT NULL,
    placed_by uuid,
    cluster_id uuid,
    CONSTRAINT ck_audit_legal_hold_reason CHECK (((length(reason) >= 1) AND (length(reason) <= 1000))),
    CONSTRAINT ck_audit_legal_hold_range CHECK ((from_ts <= to_ts)),
    CONSTRAINT ck_audit_legal_hold_selects CHECK ((num_nonnulls(from_ts, to_ts, cluster_id, username, action, target_type, target_name) > 0))
)
WITH (autovacuum_vacuum_insert_scale_factor='0', autovacuum_vacuum_insert_threshold='1000', autovacuum_freeze_min_age='0');

ALTER TABLE ONLY audit_legal_hold
    ADD CONSTRAINT pk_audit_legal_hold PRIMARY KEY (id);

CREATE TABLE audit_legal_hold_release (
    released_at timestamp with time zone DEFAULT now() NOT NULL,
    reason text NOT NULL,
    released_by_username text NOT NULL,
    hold_id uuid NOT NULL,
    released_by uuid,
    CONSTRAINT ck_audit_legal_hold_release_reason CHECK (((length(reason) >= 1) AND (length(reason) <= 1000)))
)
WITH (autovacuum_vacuum_insert_scale_factor='0', autovacuum_vacuum_insert_threshold='1000', autovacuum_freeze_min_age='0');

ALTER TABLE ONLY audit_legal_hold_release
    ADD CONSTRAINT pk_audit_legal_hold_release PRIMARY KEY (hold_id);

ALTER TABLE ONLY audit_legal_hold_release
    ADD CONSTRAINT fk_audit_legal_hold_release_hold FOREIGN KEY (hold_id) REFERENCES audit_legal_hold(id);

COMMENT ON COLUMN audit_legal_hold.reason IS 'Personal data: shown to holders of audit:hold and to whoever decides about a release, never logged.';
--rollback DROP TABLE IF EXISTS audit_legal_hold_release;
--rollback DROP TABLE IF EXISTS audit_legal_hold;

--changeset rahdar:kernel-auditfeed-0002-legal-hold-guard splitStatements:false
CREATE FUNCTION audit_legal_hold_guard() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    RAISE EXCEPTION 'legal holds and their releases are never changed or deleted' USING ERRCODE = 'check_violation';
END
$$;
--rollback DROP FUNCTION IF EXISTS audit_legal_hold_guard CASCADE;

--changeset rahdar:kernel-auditfeed-0002-legal-hold-guard-triggers splitStatements:true
CREATE TRIGGER tg_audit_legal_hold_guard BEFORE UPDATE OR DELETE ON audit_legal_hold FOR EACH ROW EXECUTE FUNCTION audit_legal_hold_guard();

CREATE TRIGGER tg_audit_legal_hold_release_guard BEFORE UPDATE OR DELETE ON audit_legal_hold_release FOR EACH ROW EXECUTE FUNCTION audit_legal_hold_guard();
--rollback DROP TRIGGER IF EXISTS tg_audit_legal_hold_guard ON audit_legal_hold;
--rollback DROP TRIGGER IF EXISTS tg_audit_legal_hold_release_guard ON audit_legal_hold_release;

-- Every release since the baseline writes audit_feed_state in the transaction that deletes audit records, and before it
-- drops a month of them. A release that respects legal holds says so in that transaction. One that does not is refused
-- here while there is a hold, so it deletes nothing.

--changeset rahdar:kernel-auditfeed-0002-purge-knows-legal-holds splitStatements:false
CREATE FUNCTION audit_purge_knows_legal_holds() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF current_setting('rahdar.legal_holds', true) IS DISTINCT FROM 'respected'
        AND EXISTS (SELECT 1 FROM audit_legal_hold h
                    WHERE NOT EXISTS (SELECT 1 FROM audit_legal_hold_release r WHERE r.hold_id = h.id)) THEN
        RAISE EXCEPTION 'The audit trail has legal holds, which this release does not know, so nothing was deleted from it. Upgrade this instance.'
            USING ERRCODE = 'check_violation';
    END IF;
    RETURN NULL;
END
$$;
--rollback DROP FUNCTION IF EXISTS audit_purge_knows_legal_holds CASCADE;

--changeset rahdar:kernel-auditfeed-0002-purge-knows-legal-holds-trigger splitStatements:true
CREATE TRIGGER tg_audit_feed_state_legal_holds BEFORE UPDATE ON audit_feed_state FOR EACH STATEMENT EXECUTE FUNCTION audit_purge_knows_legal_holds();
--rollback DROP TRIGGER IF EXISTS tg_audit_feed_state_legal_holds ON audit_feed_state;
