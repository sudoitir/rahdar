--liquibase formatted sql

-- What an approval plugin handed over, waiting for the moment it is disabled. The versions have the shape of
-- approval_policy_version and move there then. Until that moment the gate does not read them, and they can be forgotten
-- without a trace in the history that only grows.

--changeset rahdar:kernel-approval-0007-approval-policy-staged splitStatements:true
CREATE TABLE approval_policy_staged (
    created_at timestamp with time zone NOT NULL,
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
    policy_id uuid NOT NULL,
    created_by uuid,
    mfa_required boolean NOT NULL,
    deleted boolean NOT NULL,
    CONSTRAINT ck_approval_policy_staged_number CHECK ((version >= 1)),
    CONSTRAINT ck_approval_policy_staged_name CHECK (((length(name) >= 1) AND (length(name) <= 100))),
    CONSTRAINT ck_approval_policy_staged_covers CHECK (((cardinality(types) + cardinality(traits)) > 0)),
    CONSTRAINT ck_approval_policy_staged_min_count CHECK ((min_count >= 0)),
    CONSTRAINT ck_approval_policy_staged_ttl CHECK (((ttl_seconds >= 60) AND (ttl_seconds <= 2592000))),
    CONSTRAINT ck_approval_policy_staged_tolerance CHECK (((tolerance_pct >= 0) AND (tolerance_pct <= 1000)))
);

ALTER TABLE ONLY approval_policy_staged
    ADD CONSTRAINT pk_approval_policy_staged PRIMARY KEY (policy_id, version);
--rollback DROP TABLE IF EXISTS approval_policy_staged;

-- One row while something waits: which plugin handed over, its two permissions, and the policies of it that could not be
-- taken, as an array of {id, name, reason}.
--changeset rahdar:kernel-approval-0007-approval-hand-over splitStatements:true
CREATE TABLE approval_hand_over (
    staged_at timestamp with time zone NOT NULL,
    plugin_id text NOT NULL,
    staged_by text NOT NULL,
    approver_permission text,
    manage_permission text,
    left_out jsonb NOT NULL,
    singleton boolean DEFAULT true NOT NULL,
    CONSTRAINT ck_approval_hand_over_singleton CHECK (singleton)
);

ALTER TABLE ONLY approval_hand_over
    ADD CONSTRAINT pk_approval_hand_over PRIMARY KEY (singleton);
--rollback DROP TABLE IF EXISTS approval_hand_over;

-- The permissions that roles got because they held the plugin's, so that they can be taken back while it still decides.
--changeset rahdar:kernel-approval-0007-approval-hand-over-grant splitStatements:true
CREATE TABLE approval_hand_over_grant (
    permission text NOT NULL,
    held_permission text NOT NULL,
    role_id uuid NOT NULL
);

ALTER TABLE ONLY approval_hand_over_grant
    ADD CONSTRAINT pk_approval_hand_over_grant PRIMARY KEY (role_id, permission);

ALTER TABLE ONLY approval_hand_over_grant
    ADD CONSTRAINT fk_approval_hand_over_grant_role FOREIGN KEY (role_id) REFERENCES role(id) ON DELETE CASCADE;
--rollback DROP TABLE IF EXISTS approval_hand_over_grant;
