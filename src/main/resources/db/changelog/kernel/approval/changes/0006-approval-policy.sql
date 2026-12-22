--liquibase formatted sql

-- Every version of every approval policy, kept for good: a change adds the next version and a deletion adds one too
-- (deleted = true). The newest version of a policy is the policy. A held request names the versions that held it, so a
-- row never changes. The id and the number of a version are the writer's to choose, and created_by is not a foreign key,
-- so that versions made elsewhere can be added as they are. min_count is the smallest effect a policy covers, ttl_seconds
-- how long a request waits, tolerance_pct how much more than approved a change may affect when it runs.

--changeset rahdar:kernel-approval-0006-approval-policy splitStatements:true
CREATE TABLE approval_policy_version (
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    min_count bigint NOT NULL,
    version integer NOT NULL,
    ttl_seconds integer NOT NULL,
    tolerance_pct integer NOT NULL,
    name text NOT NULL,
    created_by_username text NOT NULL,
    types text[] NOT NULL,
    traits text[] NOT NULL,
    environment_ids uuid[] NOT NULL,
    cluster_ids uuid[] NOT NULL,
    policy_id uuid DEFAULT uuidv7() NOT NULL,
    created_by uuid,
    mfa_required boolean NOT NULL,
    deleted boolean DEFAULT false NOT NULL,
    CONSTRAINT ck_approval_policy_version_number CHECK ((version >= 1)),
    CONSTRAINT ck_approval_policy_version_name CHECK (((length(name) >= 1) AND (length(name) <= 100))),
    CONSTRAINT ck_approval_policy_version_covers CHECK (((cardinality(types) + cardinality(traits)) > 0)),
    CONSTRAINT ck_approval_policy_version_min_count CHECK ((min_count >= 0)),
    CONSTRAINT ck_approval_policy_version_ttl CHECK (((ttl_seconds >= 60) AND (ttl_seconds <= 2592000))),
    CONSTRAINT ck_approval_policy_version_tolerance CHECK (((tolerance_pct >= 0) AND (tolerance_pct <= 1000)))
)
WITH (autovacuum_vacuum_insert_scale_factor='0', autovacuum_vacuum_insert_threshold='1000', autovacuum_freeze_min_age='0');

ALTER TABLE ONLY approval_policy_version
    ADD CONSTRAINT pk_approval_policy_version PRIMARY KEY (policy_id, version);
--rollback DROP TABLE IF EXISTS approval_policy_version;

--changeset rahdar:kernel-approval-0006-approval-policy-guard splitStatements:false
CREATE FUNCTION approval_policy_version_guard() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    RAISE EXCEPTION 'approval policy versions are never changed: add a new one' USING ERRCODE = 'check_violation';
END
$$;
--rollback DROP FUNCTION IF EXISTS approval_policy_version_guard CASCADE;

--changeset rahdar:kernel-approval-0006-approval-policy-guard-trigger splitStatements:true
CREATE TRIGGER tg_approval_policy_version_guard BEFORE UPDATE OR DELETE ON approval_policy_version FOR EACH ROW EXECUTE FUNCTION approval_policy_version_guard();
--rollback DROP TRIGGER IF EXISTS tg_approval_policy_version_guard ON approval_policy_version;
