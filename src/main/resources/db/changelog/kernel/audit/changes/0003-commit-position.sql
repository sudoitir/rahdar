--liquibase formatted sql

-- Audit positions come from commit_position() (ADR-0291). An update that changes nothing still keeps its position, except
-- on a row that a restore put before older ones: that one moves to the end, where receivers find it.

--changeset rahdar:kernel-audit-0003-commit-position splitStatements:false rollbackSplitStatements:false
CREATE OR REPLACE FUNCTION audit_event_position() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF TG_OP = 'UPDATE' AND (to_jsonb(NEW) - 'pos_txid' - 'pos_seq') = (to_jsonb(OLD) - 'pos_txid' - 'pos_seq')
            AND NOT EXISTS (SELECT 1 FROM commit_counter_break b
                WHERE b.source = 'audit_event' AND OLD.pos_seq > b.after_seq AND OLD.pos_txid < b.below) THEN
        NEW.pos_txid := OLD.pos_txid;
        NEW.pos_seq := OLD.pos_seq;
        RETURN NEW;
    END IF;
    NEW.pos_txid := commit_position();
    NEW.pos_seq := nextval('audit_event_position_seq');
    RETURN NEW;
END
$$;
--rollback CREATE OR REPLACE FUNCTION audit_event_position() RETURNS trigger
--rollback     LANGUAGE plpgsql
--rollback     AS $$
--rollback BEGIN
--rollback     IF TG_OP = 'UPDATE' AND (to_jsonb(NEW) - 'pos_txid' - 'pos_seq') = (to_jsonb(OLD) - 'pos_txid' - 'pos_seq') THEN
--rollback         NEW.pos_txid := OLD.pos_txid;
--rollback         NEW.pos_seq := OLD.pos_seq;
--rollback         RETURN NEW;
--rollback     END IF;
--rollback     NEW.pos_txid := pg_current_xact_id();
--rollback     NEW.pos_seq := nextval('audit_event_position_seq');
--rollback     RETURN NEW;
--rollback END
--rollback $$;
