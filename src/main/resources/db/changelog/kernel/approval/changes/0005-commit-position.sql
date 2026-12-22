--liquibase formatted sql

-- Event positions come from commit_position() (ADR-0291), and the positions stored so far are looked at once: here, because
-- this is the last module that has any. Everything below does nothing on a database that was never restored.

--changeset rahdar:kernel-approval-0005-commit-position splitStatements:false rollbackSplitStatements:false
CREATE OR REPLACE FUNCTION held_operation_event_guard() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF TG_OP = 'INSERT' THEN
        NEW.txid := commit_position();
        NEW.at := now();
        RETURN NEW;
    END IF;
    IF TG_OP = 'UPDATE' THEN
        IF (to_jsonb(NEW) - 'txid') = (to_jsonb(OLD) - 'txid')
                AND EXISTS (SELECT 1 FROM commit_counter_break b
                    WHERE b.source = 'held_operation_event' AND OLD.seq > b.after_seq AND OLD.txid < b.below) THEN
            NEW.txid := commit_position();
            RETURN NEW;
        END IF;
        RAISE EXCEPTION 'held operation events are never changed' USING ERRCODE = 'check_violation';
    END IF;
    IF EXISTS (SELECT 1 FROM held_operation WHERE id = OLD.held_id) THEN
        RAISE EXCEPTION 'held operation events go only with their operation' USING ERRCODE = 'check_violation';
    END IF;
    RETURN OLD;
END
$$;
--rollback CREATE OR REPLACE FUNCTION held_operation_event_guard() RETURNS trigger
--rollback     LANGUAGE plpgsql
--rollback     AS $$
--rollback BEGIN
--rollback     IF TG_OP = 'INSERT' THEN
--rollback         NEW.txid := pg_current_xact_id();
--rollback         NEW.at := now();
--rollback         RETURN NEW;
--rollback     END IF;
--rollback     IF TG_OP = 'UPDATE' THEN
--rollback         RAISE EXCEPTION 'held operation events are never changed' USING ERRCODE = 'check_violation';
--rollback     END IF;
--rollback     IF EXISTS (SELECT 1 FROM held_operation WHERE id = OLD.held_id) THEN
--rollback         RAISE EXCEPTION 'held operation events go only with their operation' USING ERRCODE = 'check_violation';
--rollback     END IF;
--rollback     RETURN OLD;
--rollback END
--rollback $$;

-- Starts the offset. It stays 0 while this server's counter is above every stored position, so replicas of the previous
-- release go on delivering during the upgrade. The locks wait for the writers already at work: whatever they wrote is
-- committed, and seen, when the next changeset looks. The receiver row holds the previous release's purge back until the
-- records it would take for delivered have moved; it belongs to no plugin and is deleted below.

--changeset rahdar:kernel-approval-0005-commit-counter-start splitStatements:false
DO $$
DECLARE
    counter bigint;
    highest bigint;
BEGIN
    LOCK TABLE ONLY audit_event IN SHARE ROW EXCLUSIVE MODE;
    LOCK TABLE ONLY held_operation_event IN SHARE ROW EXCLUSIVE MODE;
    counter := pg_current_xact_id()::text::bigint;
    highest := coalesce(greatest(
        (SELECT max(pos_txid) FROM audit_event),
        (SELECT max(pos_txid) FROM audit_receiver),
        (SELECT max(txid) FROM held_operation_event))::text::bigint, 0);
    IF highest > counter THEN
        UPDATE commit_counter
        SET server_started = pg_postmaster_start_time(), txid_offset = highest + 4294967296 - counter,
            reached = highest + 4294967296;
        INSERT INTO audit_receiver (plugin_id) VALUES ('core:position-repair') ON CONFLICT DO NOTHING;
    ELSE
        UPDATE commit_counter SET server_started = pg_postmaster_start_time(), txid_offset = 0, reached = counter;
    END IF;
END
$$;
--rollback UPDATE commit_counter SET server_started = NULL, txid_offset = 0, reached = 0;

-- Finds earlier restores. The sequence was restored with the rows and kept counting, so read in its order the transaction
-- ids drop where a restore happened. Transactions that overlap make small drops too: a drop counts only when this server
-- has not reached the ids before it, or when records follow it that began over ten minutes after them, longer than
-- transactions here may run. What retention removed since such a restore was never sent, because the purge took it for
-- delivered: the receivers get a gap. Its count is a ceiling, since a record whose outcome changed used two numbers.

--changeset rahdar:kernel-approval-0005-commit-counter-breaks splitStatements:false
DO $$
DECLARE
    counter xid8 := pg_current_xact_id();
    retained timestamp with time zone;
    b record;
    last_seq bigint;
    missing bigint;
BEGIN
    INSERT INTO commit_counter_break (known_at, after_seq, below, source)
    SELECT coalesce(min(seen) FILTER (WHERE txid = top), max(acked) FILTER (WHERE txid = top)),
        min(seq) FILTER (WHERE txid = top), least(top, (counter::text::bigint + 1)::text::xid8), 'audit_event'
    FROM (SELECT txid, seq, ts, acked, max(txid) OVER w AS top, max(ts) OVER w AS seen
        FROM (SELECT pos_txid AS txid, pos_seq AS seq, ts, NULL::timestamp with time zone AS acked FROM audit_event
            UNION ALL
            SELECT pos_txid, pos_seq, NULL, acked_at FROM audit_receiver WHERE pos_seq > 0) known
        WINDOW w AS (ORDER BY seq ROWS UNBOUNDED PRECEDING)) ordered
    GROUP BY top
    HAVING (top > counter AND bool_or(txid <= counter))
        OR max(ts) FILTER (WHERE txid < top) > min(seen) FILTER (WHERE txid = top) + interval '10 minutes';

    INSERT INTO commit_counter_break (known_at, after_seq, below, source)
    SELECT min(seen) FILTER (WHERE txid = top), min(seq) FILTER (WHERE txid = top),
        least(top, (counter::text::bigint + 1)::text::xid8), 'held_operation_event'
    FROM (SELECT txid, seq, at AS ts, max(txid) OVER w AS top, max(at) OVER w AS seen
        FROM held_operation_event WINDOW w AS (ORDER BY seq ROWS UNBOUNDED PRECEDING)) ordered
    GROUP BY top
    HAVING (top > counter AND bool_or(txid <= counter))
        OR max(ts) FILTER (WHERE txid < top) > min(seen) FILTER (WHERE txid = top) + interval '10 minutes';

    IF EXISTS (SELECT 1 FROM commit_counter_break WHERE source = 'audit_event') THEN
        INSERT INTO audit_receiver (plugin_id) VALUES ('core:position-repair') ON CONFLICT DO NOTHING;
    END IF;

    SELECT retained_from INTO retained FROM audit_feed_state;
    FOR b IN SELECT k.known_at, k.after_seq, k.below FROM commit_counter_break k
            WHERE k.source = 'audit_event' AND k.known_at < retained LOOP
        last_seq := least(
            (SELECT max(e.pos_seq) FROM audit_event e WHERE e.pos_seq > b.after_seq AND e.pos_txid < b.below),
            (SELECT min(e.pos_seq) - 1 FROM audit_event e WHERE e.pos_seq > b.after_seq AND e.ts > retained));
        missing := last_seq - b.after_seq
            - (SELECT count(*) FROM audit_event e WHERE e.pos_seq > b.after_seq AND e.pos_seq <= last_seq);
        IF missing > 0 THEN
            INSERT INTO audit_receiver_gap (count, first_ts, last_ts, plugin_id)
            SELECT missing, b.known_at, retained, r.plugin_id FROM audit_receiver r WHERE r.pos_txid >= b.below;
        END IF;
    END LOOP;
END
$$;
--rollback DELETE FROM commit_counter_break;

-- Gives the records written after such a restore a new position, oldest first and 500 to a transaction. A run that is cut
-- off goes on where it stopped: a record that has moved is no longer one of them.

--changeset rahdar:kernel-approval-0005-commit-counter-repair runInTransaction:false splitStatements:false
DO $$
DECLARE
    r record;
    moved integer := 0;
BEGIN
    IF EXISTS (SELECT 1 FROM commit_counter_break) THEN
        FOR r IN SELECT e.id, e.ts FROM audit_event e
                WHERE EXISTS (SELECT 1 FROM commit_counter_break b
                    WHERE b.source = 'audit_event' AND e.pos_seq > b.after_seq AND e.pos_txid < b.below)
                ORDER BY e.pos_seq LOOP
            UPDATE audit_event SET pos_seq = pos_seq WHERE id = r.id AND ts = r.ts;
            moved := moved + 1;
            IF moved % 500 = 0 THEN
                COMMIT;
            END IF;
        END LOOP;
        FOR r IN SELECT e.seq FROM held_operation_event e
                WHERE EXISTS (SELECT 1 FROM commit_counter_break b
                    WHERE b.source = 'held_operation_event' AND e.seq > b.after_seq AND e.txid < b.below)
                ORDER BY e.seq LOOP
            UPDATE held_operation_event SET txid = txid WHERE seq = r.seq;
            moved := moved + 1;
            IF moved % 500 = 0 THEN
                COMMIT;
            END IF;
        END LOOP;
    END IF;
    DELETE FROM audit_receiver WHERE plugin_id = 'core:position-repair';
END
$$;
--rollback SELECT 1;
