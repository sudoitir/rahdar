--liquibase formatted sql

-- A plugin that kept the audit trail hands it over (ADR-0308): one row for each plugin that does or has done so. While
-- done_at is null its chain is being copied; copied_seq is the last entry that is here and compared_seq the last entry of
-- the product's own chain that was looked for in the copy. Once done_at is set the plugin never starts again: its chain
-- goes on here. problem says why the copy stands still; verification is how far
-- what is here was verified, and what was found. Purging the plugin deletes its row of plugin_install and with it this
-- one, in a release that does not know the table too, so it can be installed again.

--changeset rahdar:kernel-auditfeed-0004-audit-hand-over splitStatements:true
CREATE TABLE audit_hand_over (
    started_at timestamp with time zone DEFAULT now() NOT NULL,
    done_at timestamp with time zone,
    first_seq bigint NOT NULL,
    copied_seq bigint NOT NULL,
    compared_seq bigint DEFAULT 0 NOT NULL,
    purged_txid bigint NOT NULL,
    purged_seq bigint NOT NULL,
    plugin_id text NOT NULL,
    started_by text NOT NULL,
    boundary_hash text NOT NULL,
    copied_hash text NOT NULL,
    problem text,
    verification jsonb,
    CONSTRAINT pk_audit_hand_over PRIMARY KEY (plugin_id),
    CONSTRAINT fk_audit_hand_over_plugin FOREIGN KEY (plugin_id) REFERENCES plugin_install (id) ON DELETE CASCADE
)
WITH (fillfactor='50', autovacuum_vacuum_scale_factor='0.0', autovacuum_vacuum_threshold='50');
--rollback DROP TABLE audit_hand_over;

-- A release that does not know the table would enable the plugin again after the switch, or after going back to that
-- release, and its chain would give out the same numbers a second time. So the database refuses it.

--changeset rahdar:kernel-auditfeed-0004-handed-over-plugin-stays-off splitStatements:false
CREATE FUNCTION audit_handed_over_plugin_stays_off() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF EXISTS (SELECT 1 FROM audit_hand_over h WHERE h.plugin_id = NEW.id AND h.done_at IS NOT NULL) THEN
        RAISE EXCEPTION 'The audit chain of the plugin % goes on without it, so it cannot be started again. Purge its data first.', NEW.id
            USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END
$$;
--rollback DROP FUNCTION IF EXISTS audit_handed_over_plugin_stays_off CASCADE;

--changeset rahdar:kernel-auditfeed-0004-handed-over-plugin-stays-off-trigger splitStatements:true
CREATE TRIGGER tg_plugin_install_audit_handed_over BEFORE INSERT OR UPDATE OF status ON plugin_install FOR EACH ROW
    WHEN (NEW.status IN ('activating', 'active', 'needs_restart')) EXECUTE FUNCTION audit_handed_over_plugin_stays_off();
--rollback DROP TRIGGER IF EXISTS tg_plugin_install_audit_handed_over ON plugin_install;
