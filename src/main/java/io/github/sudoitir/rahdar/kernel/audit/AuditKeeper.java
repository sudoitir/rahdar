package io.github.sudoitir.rahdar.kernel.audit;

import io.github.sudoitir.rahdar.kernel.plugin.PluginApi;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * A plugin that keeps the audit trail in a hash chain of its own, holds records back or sends them on, and can hand that
 * over so that the product goes on with it (ADR-0308). It declares {@code audit.receive} and provides exactly one bean.
 *
 * <p>The plugin only answers. An administrator starts the hand-over: from then on its holds are kept as legal holds of the
 * product too, and its chain is copied in the background while the plugin goes on as before. Disabling or uninstalling the
 * plugin is the switch. There is no way back after it, because the chain goes on elsewhere.
 *
 * <p>None of this may depend on a licence: an expired one must not keep anybody from leaving. Every call has a time limit,
 * and {@link #entries}, {@link #keeping}, {@link #holds} and {@link #destinations} are called again and again.
 *
 * <p>After the switch another replica can still deliver a batch that was on its way. Ask {@link AuditHandOver#handedOver()}
 * after taking the lock of the chain and before adding to it, and in the same way before sending, and do neither when it says
 * yes.
 */
@PluginApi
public interface AuditKeeper {

    Keeping keeping();

    /** The entries after number {@code after}, in order, at most {@code limit}. */
    List<Entry> entries(long after, int limit);

    /** Every hold there is, also the released ones. */
    List<Hold> holds();

    List<Destination> destinations();

    /**
     * Stops the plugin on every replica, for as long as what is returned is open: nothing is added to the chain, sent, or
     * changed about holds and destinations. Do it with the locks of one database transaction, so that it ends by itself when
     * this process does.
     *
     * @param atMost end it by yourself after this long, with a time limit of the database on that transaction; the switch is
     *     given up well before
     * @throws RuntimeException when something else is at work and the locks could not be had soon
     */
    Stopped stop(Duration atMost);

    /** How things are while the plugin is stopped. Closing it lets the plugin go on. */
    @PluginApi
    interface Stopped extends AutoCloseable {

        /**
         * Asked again right before the switch is committed. Read it in the transaction that holds the locks, and throw when that has
         * ended: another replica may then have gone on with the chain.
         */
        Chain chain();

        List<Hold> holds();

        List<Destination> destinations();

        /**
         * The credentials of a destination by name: {@code signingKey} of a webhook, {@code token} of Splunk, {@code apiKey}
         * or {@code password} of Elasticsearch. They are sealed at once. Never put one in a message of an exception.
         */
        Map<String, String> credentials(UUID destinationId);

        @Override
        void close();
    }

    /**
     * @param retention how long the plugin keeps entries; null for ever
     * @param destinationsPermission the plugin's permission to change destinations. Its holders get those for audit
     *     destinations and the audit chain. Null for none
     * @param holdsPermission the same for legal holds
     * @param operationTypes the plugin's operation types that approval policies may name, and what each is called in the
     *     product. A policy that names the first gets the second as well
     * @param alertChannels the names of the notification channels that hear from the plugin when a delivery fails. They hear
     *     nothing afterwards, which is said to whoever switches
     * @param notCarried what else ends with the plugin, a short sentence each
     */
    @PluginApi
    record Keeping(
            Chain chain,
            Duration retention,
            String destinationsPermission,
            String holdsPermission,
            Map<String, String> operationTypes,
            List<String> alertChannels,
            List<String> notCarried) {

        public Keeping {
            operationTypes = operationTypes == null ? Map.of() : Map.copyOf(operationTypes);
            alertChannels = alertChannels == null ? List.of() : List.copyOf(alertChannels);
            notCarried = notCarried == null ? List.of() : List.copyOf(notCarried);
        }
    }

    /**
     * @param firstSeq the oldest entry still there; 1 when none was removed
     * @param boundaryHash the hash of the entry before it, 64 zeros before the first
     * @param headSeq the newest entry; 0 when there is none
     * @param purged the position in the trail up to which records have no entry, {@link AuditPosition#START} for none
     * @param bytes about how large it is in the database; null when that is not known
     */
    @PluginApi
    record Chain(long firstSeq, String boundaryHash, long headSeq, String headHash, AuditPosition purged, Long bytes) {}

    @PluginApi
    enum EntryKind {
        /** One audit record. */
        EVENT,
        /** Records were lost before they got an entry. */
        GAP,
        /** Repeats the head. */
        ANCHOR
    }

    /**
     * One entry. Numbers are dense, and {@code hash} is SHA-256 of {@code prevHash}, a line feed and {@code body}, in
     * lower-case hex.
     *
     * @param position of the record in the trail, as it was delivered; null for anything but an EVENT, like {@code eventId}
     * @param body canonical JSON: compact, with the keys of every object sorted and exactly these keys. A null is written, never
     *     left out.
     *     <ul>
     *       <li>EVENT: {@code action, affectedCount, clusterId, clusterName, dryRun, error, id, nodeId, outcome, outcomeDetail,
     *           params, parentId, position, requestId, sourceIp, targetName, targetType, ts, userId, username}, as the {@link
     *           AuditRecord} has them. {@code id} is {@code eventId}, {@code ts} is {@code ts} as {@link Instant#toString}
     *           writes it, {@code position} has {@code seq} and {@code txid}, and {@code params} and {@code outcomeDetail} are
     *           the JSON they hold, not a string with it
     *       <li>GAP: {@code count}, null when it is not known, {@code from} and {@code to}
     *       <li>ANCHOR: {@code at}, and {@code headHash} and {@code headSeq} of the entry before it
     *     </ul>
     *     The copy stops at an entry whose number, link or hash is wrong, whose {@code id}, {@code ts} or {@code position} is not
     *     that of the entry, or that is not a GAP or an ANCHOR as it says. Any other difference from the audit trail is not
     *     refused, because it can be evidence: whoever switches sees how many there are, with the first, and has to accept
     *     them. Every later verification finds them again.
     */
    @PluginApi
    record Entry(
            long seq,
            EntryKind kind,
            AuditPosition position,
            Long eventId,
            Instant ts,
            String prevHash,
            String hash,
            String body) {

        /** An audit record must not reach a log. */
        @Override
        public String toString() {
            return "Entry[seq=" + seq + ", kind=" + kind + "]";
        }
    }

    /**
     * A hold with the id it keeps.
     *
     * @param placedById null when it is not known, like the names
     * @param releasedAt null while it is active
     */
    @PluginApi
    record Hold(
            UUID id,
            String reason,
            AuditHold records,
            UUID placedById,
            String placedBy,
            Instant placedAt,
            UUID releasedById,
            String releasedBy,
            Instant releasedAt,
            String releaseReason) {

        /** Reasons are personal data. */
        @Override
        public String toString() {
            return "Hold[id=" + id + ", active=" + (releasedAt == null) + "]";
        }
    }

    @PluginApi
    enum DestinationKind {
        SYSLOG,
        WEBHOOK,
        SPLUNK_HEC,
        ELASTIC
    }

    /**
     * Where entries are sent, with the id it keeps.
     *
     * @param settings {@code host}, {@code port}, {@code facility}, {@code structuredDataId} and {@code hostname} for syslog;
     *     {@code url} for the others; {@code sourceType} for Splunk, which its searches go by; {@code index} and {@code username} for Elasticsearch; {@code caPem} for all
     * @param lastEntry the number of the last entry it has
     * @param lastPosition the position of the last record it has
     * @param lastAt when that record was written; null when it has none
     * @param pausedBecause why nothing is sent although it is on, a short sentence; null when it is sent
     */
    @PluginApi
    record Destination(
            UUID id,
            String name,
            DestinationKind kind,
            boolean enabled,
            Map<String, String> settings,
            long lastEntry,
            AuditPosition lastPosition,
            Instant lastAt,
            String pausedBecause) {

        public Destination {
            settings = settings == null ? Map.of() : Map.copyOf(settings);
        }

        /** The path of an address can be a credential. */
        @Override
        public String toString() {
            return "Destination[id=" + id + ", kind=" + kind + "]";
        }
    }
}
