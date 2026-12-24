package io.github.sudoitir.rahdar.feature.auditexport;

import io.github.sudoitir.rahdar.feature.auditexport.AuditDestination.Facts;
import io.github.sudoitir.rahdar.feature.auditexport.wire.DestinationAddresses;
import io.github.sudoitir.rahdar.feature.auditexport.wire.SendException;
import io.github.sudoitir.rahdar.feature.auditexport.wire.Sender;
import io.github.sudoitir.rahdar.feature.auditexport.wire.Senders;
import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditPosition;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.audit.AuditedChange;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditFollowers;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditFollowers.Delivery;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditRetentionGuard;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.core.Ids;
import io.github.sudoitir.rahdar.kernel.core.LockTimeouts;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.core.StalePreviewException;
import io.github.sudoitir.rahdar.kernel.gate.Gated;
import io.github.sudoitir.rahdar.kernel.gate.Operation;
import io.github.sudoitir.rahdar.kernel.gate.OperationGate;
import io.github.sudoitir.rahdar.kernel.gate.PackedText;
import io.github.sudoitir.rahdar.kernel.gate.SeenState;
import io.github.sudoitir.rahdar.kernel.lifecycle.LifecycleRegistry;
import io.github.sudoitir.rahdar.kernel.replica.ReplicaRegistry;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * The security tools that receive the audit chain (ADR-0307): adding, changing, testing and deleting them. Every change goes
 * through the gate. A secret is taken and never given back, and so are the path and the query of an address, which often are
 * the credential.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class AuditDestinations {

    static final String CREATE = "audit-destination.create";
    static final String UPDATE = "audit-destination.update";
    static final String DELETE = "audit-destination.delete";
    static final String SKIP = "audit-destination.skip";
    static final String RESEND = "audit-destination.resend";

    static final int MAX = 20;

    private static final String MAY =
            "@perm.can(T(io.github.sudoitir.rahdar.feature.auditexport.AuditExportPermissions).FORWARD)";

    private static final String TARGET_TYPE = "AUDIT_DESTINATION";
    static final int MAX_NAME = 100;
    private static final int MAX_SECRET = 4096;
    private static final String SIGNING_KEY = "signingKey";
    private static final String API_KEY = "apiKey";
    private static final String PASSWORD = "password";

    /** The path of an address that has none, which takes a stored one away. */
    private static final String NO_PATH = "/";

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final DestinationStore store;
    private final DestinationSenders senders;
    private final DestinationAddresses addresses;
    private final ChainStore chainStore;
    private final AuditChain chain;
    private final AuditFollowers followers;
    private final AuditRetentionGuard guard;
    private final LifecycleRegistry stores;
    private final ReplicaRegistry replicas;
    private final OperationGate gate;
    private final AuditService audit;
    private final AuditedChange changes;
    private final ActorResolver actors;
    private final Clock clock;

    /** @param secrets by name; on a change, one that is left out stays as it is */
    public record Request(
            String name,
            AuditDestinationKind kind,
            boolean enabled,
            AuditDestinationSettings settings,
            Map<String, String> secrets) {

        /** The secrets are never printed. */
        @Override
        public String toString() {
            return "Request[name=" + name + ", kind=" + kind + "]";
        }
    }

    /**
     * A destination and how far it is.
     *
     * @param head the newest entry of the chain
     * @param waitingSince when the oldest of what it does not have was written; null when it has all
     * @param keptUntil when retention may remove the oldest entry it does not have; null when none waits or entries are kept
     *     for ever
     * @param refusedEntry the entry it refused when that was sent alone, which can be left out; null when there is none
     */
    public record Status(
            AuditDestination destination,
            long head,
            Optional<Delivery> delivery,
            Instant waitingSince,
            Instant keptUntil,
            Long refusedEntry) {}

    /** @param reason null when it was sent */
    public record TestResult(boolean sent, String reason, String message) {}

    /**
     * What a destination would get again.
     *
     * @param firstEntry the first entry it gets
     * @param firstAt when that was written
     * @param entries how many it gets up to its place: those it has already, and any from before it was added
     * @param complete false when the chain may not have all that was recorded since that time, because retention removed it
     *     or the chain began later
     */
    public record Resend(long firstEntry, Instant firstAt, long entries, boolean complete) {}

    // ---- what the gate holds -------------------------------------------------------------------------

    /**
     * @param secrets all of them, packed: the gate normalises text, and a secret has to stay as it was given
     * @param turnsChainOn whether the chain was off when this was asked for
     */
    record DestinationCreateParams(
            String name,
            AuditDestinationKind kind,
            boolean enabled,
            AuditDestinationSettings settings,
            List<String> secretNames,
            String secrets,
            boolean turnsChainOn) {

        @Override
        public String toString() {
            return "DestinationCreateParams[name=" + name + ", kind=" + kind + "]";
        }
    }

    /** @param secrets the ones that are new, packed; null when there are none */
    record DestinationUpdateParams(
            UUID id,
            Facts before,
            String name,
            boolean enabled,
            AuditDestinationSettings settings,
            List<String> secretNames,
            String secrets) {

        @Override
        public String toString() {
            return "DestinationUpdateParams[id=" + id + ", name=" + name + "]";
        }
    }

    record DestinationDeleteParams(UUID id, Facts before) {}

    /** @param entry the number of the entry that is left out */
    record DestinationSkipParams(UUID id, String name, long entry) {}

    /**
     * @param before the destination as it was when this was asked for: older records go nowhere else
     * @param from the time that was asked for
     * @param entry the number of the first entry that is sent again
     * @param entries how many they were when this was asked for. What it gets until this runs comes on top
     */
    record DestinationResendParams(
            UUID id, Facts before, Instant from, long entry, Instant entryAt, long entries, boolean complete) {}

    // ---- reading -------------------------------------------------------------------------------------

    @PreAuthorize(MAY)
    public List<Status> list() {
        long head = chainStore.state().headSeq();
        return store.all().stream().map(d -> status(d, head)).toList();
    }

    @PreAuthorize(MAY)
    public Status get(UUID id) {
        return status(require(id), chainStore.state().headSeq());
    }

    private Status status(AuditDestination destination, long head) {
        Optional<Delivery> delivery = followers.delivery(follower(destination.id()));
        Optional<ChainEntry> next = next(destination);
        // The trail and the chain have a retention each, so either can still have what the other has not.
        Optional<Instant> waitingSince = Stream.concat(
                        next.map(ChainEntry::ts).stream(), delivery.map(Delivery::waitingSince).stream())
                .min(Comparator.naturalOrder());
        return new Status(
                destination,
                head,
                delivery,
                waitingSince.orElse(null),
                waitingSince.flatMap(this::keptUntil).orElse(null),
                refused(next, delivery).map(ChainEntry::seq).orElse(null));
    }

    /** The first entry it does not have. */
    private Optional<ChainEntry> next(AuditDestination destination) {
        AuditPosition position = followers.position(follower(destination.id())).orElse(AuditPosition.START);
        return chainStore.after(destination.cursor(), position, 1).stream().findFirst();
    }

    /** An entry goes when it is past the retention of the chain, and nobody is waited for any longer. */
    private Optional<Instant> keptUntil(Instant written) {
        Instant waited = guard.waitsUntil(written);
        return stores.retention(ChainRetention.ID)
                .map(written::plus)
                .map(retained -> retained.isAfter(waited) ? retained : waited);
    }

    static String follower(UUID id) {
        return AuditFollowers.part(AuditExportModule.ID, id);
    }

    /** What an alert and the record of a gap call it. */
    static String title(String name) {
        return "Audit destination " + name;
    }

    // ---- changes -------------------------------------------------------------------------------------

    @PreAuthorize(MAY)
    public Status create(Request request) {
        return get(gatedCreate(planCreate(request)));
    }

    @PreAuthorize(MAY)
    public Status update(UUID id, Request request) {
        gatedUpdate(planUpdate(id, request));
        return get(id);
    }

    @PreAuthorize(MAY)
    public void delete(UUID id) {
        gatedDelete(new DestinationDeleteParams(id, require(id).facts()));
    }

    /**
     * Leaves out the entry this destination refuses, so that the ones after it arrive. It is never done by itself.
     *
     * @param entry its number, so that nobody leaves out another one than they looked at
     */
    @PreAuthorize(MAY)
    public Status skip(UUID id, long entry) {
        AuditDestination destination = require(id);
        requireRefused(destination, entry);
        gatedSkip(new DestinationSkipParams(id, destination.name(), entry));
        return get(id);
    }

    /** What {@link #resend} would send. It changes nothing. */
    @PreAuthorize(MAY)
    public Resend previewResend(UUID id, Instant from) {
        return planned(require(id), from);
    }

    /**
     * Sends again what was written at {@code from} or later, and then goes on as before. What a receiver lost on its own side
     * cannot be seen from here, so somebody has to ask for it.
     */
    @PreAuthorize(MAY)
    public Status resend(UUID id, Instant from) {
        AuditDestination destination = require(id);
        Resend planned = planned(destination, from);
        gatedResend(new DestinationResendParams(
                id,
                destination.facts(),
                from,
                planned.firstEntry(),
                planned.firstAt(),
                planned.entries(),
                planned.complete()));
        return get(id);
    }

    private Resend planned(AuditDestination destination, Instant from) {
        ChainEntry first = chainStore
                .firstSince(from)
                .filter(entry -> entry.seq() <= destination.cursor())
                .orElseThrow(() -> new ConflictException(
                        AuditExportProblems.AUDIT_DESTINATION_NOTHING_TO_RESEND,
                        "The chain has no entry from then on that this destination has already, so there is nothing to"
                                + " send again."));
        ChainState state = chainStore.state();
        // It can also have begun after records that the trail has.
        boolean complete = state.purgedPosition().equals(AuditPosition.START) || first.seq() > state.firstSeq();
        return new Resend(first.seq(), first.ts(), destination.cursor() - first.seq() + 1, complete);
    }

    private DestinationCreateParams planCreate(Request request) {
        String name = nameOf(request);
        if (request.kind() == null) {
            throw new IllegalArgumentException("kind: is needed");
        }
        AuditDestinationSettings asked = settingsOf(request, request.kind());
        AuditDestinationSettings settings = asked.withoutPath().withSourceType(request.kind(), null);
        Map<String, String> secrets = withPath(given(request, request.kind()), asked.path());
        secrets.remove(AuditDestination.URL_PATH, NO_PATH);
        requireComplete(request.kind(), settings, secrets.keySet());
        requireRoomFor(name);
        return new DestinationCreateParams(
                name,
                request.kind(),
                request.enabled(),
                settings,
                List.copyOf(secrets.keySet()),
                packed(secrets),
                !chainStore.state().running());
    }

    private DestinationUpdateParams planUpdate(UUID id, Request request) {
        AuditDestination before = require(id);
        if (request.kind() != null && request.kind() != before.kind()) {
            throw new IllegalArgumentException("kind: cannot be changed. Add another destination");
        }
        String name = nameOf(request);
        AuditDestinationSettings asked = settingsOf(request, before.kind());
        AuditDestinationSettings settings = asked.withoutPath().withSourceType(before.kind(), before.settings());
        Map<String, String> secrets = given(request, before.kind());
        // What takes away a path that is not there is no change of it.
        String path = NO_PATH.equals(asked.path()) && !before.hasPath() ? null : asked.path();
        if (path != null || settings.isElsewhere(before.settings())) {
            requireGivenAgain(before, secrets, path);
        }
        withPath(secrets, path);
        requireComplete(
                before.kind(),
                settings,
                combined(before, settings, namesOnly(before.secretNames()), secrets)
                        .keySet());
        requireNameFree(name, id);
        return new DestinationUpdateParams(
                id,
                before.facts(),
                name,
                request.enabled(),
                settings,
                List.copyOf(secrets.keySet()),
                secrets.isEmpty() ? null : packed(secrets));
    }

    /** What was given for one address is not sent to another by somebody who may not know it. */
    private static void requireGivenAgain(AuditDestination before, Map<String, String> secrets, String path) {
        String why =
                ", because the host, the port, the path or the trusted certificates change and what is stored was given for"
                        + " the address before";
        if (!before.credentialNames().isEmpty() && secrets.isEmpty()) {
            throw new IllegalArgumentException("secrets: enter them again" + why);
        }
        if (before.hasPath() && path == null) {
            throw new IllegalArgumentException("settings.url: enter the path again, or / for none" + why);
        }
    }

    // ---- for the gate --------------------------------------------------------------------------------

    @PreAuthorize(MAY)
    public String stateNow(DestinationCreateParams p) {
        requireRoomFor(p.name());
        return "absent";
    }

    @PreAuthorize(MAY)
    public String stateNow(DestinationUpdateParams p) {
        requireNameFree(p.name(), p.id());
        return SeenState.key(require(p.id()).facts());
    }

    @PreAuthorize(MAY)
    public String stateNow(DestinationDeleteParams p) {
        return SeenState.key(require(p.id()).facts());
    }

    @PreAuthorize(MAY)
    public String stateNow(DestinationSkipParams p) {
        requireRefused(require(p.id()), p.entry());
        return Long.toString(p.entry());
    }

    @PreAuthorize(MAY)
    public String stateNow(DestinationResendParams p) {
        AuditDestination destination = require(p.id());
        requireBehind(destination, chainStore.state(), p.entry());
        return SeenState.key(destination.facts());
    }

    @PreAuthorize(MAY)
    public void replay(DestinationCreateParams p) {
        gatedCreate(p);
    }

    @PreAuthorize(MAY)
    public void replay(DestinationUpdateParams p) {
        gatedUpdate(p);
    }

    @PreAuthorize(MAY)
    public void replay(DestinationDeleteParams p) {
        gatedDelete(p);
    }

    @PreAuthorize(MAY)
    public void replay(DestinationSkipParams p) {
        gatedSkip(p);
    }

    @PreAuthorize(MAY)
    public void replay(DestinationResendParams p) {
        gatedResend(p);
    }

    @Gated(CREATE)
    private UUID gatedCreate(DestinationCreateParams p) {
        return gate.run(Operation.of(p), () -> {
            Map<String, String> secrets = unpacked(p.secrets());
            addresses.requireAllowed("settings", p.settings().target());
            chain.turnOnForDestination();
            AuditEvent event = begin(
                    "CREATE_AUDIT_DESTINATION",
                    p.name(),
                    recorded(p.name(), p.kind(), p.enabled(), p.settings(), secrets));
            UUID id = run(event, () -> {
                ChainState state = chainStore.lock();
                if (!state.running()) {
                    throw SeenState.stale();
                }
                requireRoomFor(p.name());
                UUID created = Ids.v7();
                AuditPosition from = followers.before(clock.instant());
                store.insert(created, p.name(), p.kind(), p.enabled(), p.settings(), secrets, state.headSeq());
                followers.follow(follower(created), from);
                followers.name(follower(created), title(p.name()));
                return created;
            });
            log.info("audit-destination added id={} kind={}", id, p.kind());
            return id;
        });
    }

    @Gated(UPDATE)
    private UUID gatedUpdate(DestinationUpdateParams p) {
        return gate.run(Operation.of(p), () -> {
            Map<String, String> given = p.secrets() == null ? Map.of() : unpacked(p.secrets());
            addresses.requireAllowed("settings", p.settings().target());
            Map<String, Object> params = recorded(p.name(), p.before().kind(), p.enabled(), p.settings(), given);
            params.put("before", recorded(p.before()));
            AuditEvent event = begin("UPDATE_AUDIT_DESTINATION", p.before().name(), params);
            return run(event, () -> {
                AuditDestination before = requireUnchanged(p.id(), p.before());
                requireNameFree(p.name(), p.id());
                store.update(
                        p.id(),
                        p.name(),
                        p.enabled(),
                        p.settings(),
                        given.isEmpty() ? null : combined(before, p.settings(), store.secrets(p.id()), given));
                followers.name(follower(p.id()), title(p.name()));
                followers.retryElsewhere(follower(p.id()));
                return p.id();
            });
        });
    }

    @Gated(DELETE)
    private UUID gatedDelete(DestinationDeleteParams p) {
        return gate.run(Operation.of(p), () -> {
            AuditEvent event = begin("DELETE_AUDIT_DESTINATION", p.before().name(), recorded(p.before()));
            return run(event, () -> {
                requireUnchanged(p.id(), p.before());
                store.delete(p.id());
                followers.unfollow(follower(p.id()));
                return p.id();
            });
        });
    }

    @Gated(SKIP)
    private UUID gatedSkip(DestinationSkipParams p) {
        return gate.run(Operation.of(p), () -> {
            AuditEvent event = begin("SKIP_AUDIT_ENTRY", p.name(), Map.of("id", p.id().toString(), "entry", p.entry()));
            return run(event, () -> {
                AuditDestination destination = store.lock(p.id()).orElseThrow(() -> missing(p.id()));
                requireRefused(destination, p.entry());
                store.skip(p.id(), p.entry());
                followers.retry(follower(p.id()));
                return p.id();
            });
        });
    }

    @Gated(RESEND)
    private UUID gatedResend(DestinationResendParams p) {
        return gate.run(Operation.of(p), () -> {
            AuditEvent event = begin(
                    "RESEND_AUDIT_ENTRIES",
                    p.before().name(),
                    Map.of(
                            "id", p.id().toString(),
                            "address", p.before().settings().shownAddress(),
                            "from", p.from().toString(),
                            "entry", p.entry()));
            return run(event, () -> {
                // The chain first, like a purge: what is sent again must not be removed in between.
                ChainState state = chainStore.lock();
                AuditDestination destination = requireUnchanged(p.id(), p.before());
                requireBehind(destination, state, p.entry());
                store.moveBack(p.id(), p.entry() - 1);
                followers.moveBack(follower(p.id()), chainStore.positionAt(p.entry() - 1, state));
                return p.id();
            });
        });
    }

    /** {@link AuditedChange#run}, with an answer for whoever meets a purge. */
    private UUID run(AuditEvent event, Supplier<UUID> change) {
        try {
            return changes.run(event, change);
        } catch (DataAccessException e) {
            if (LockTimeouts.is(e)) {
                throw new ConflictException(
                        AuditExportProblems.AUDIT_CHAIN_BUSY,
                        "Old audit records are being deleted at this moment, so nothing was changed. Try again in a"
                                + " minute.",
                        e);
            }
            throw e;
        }
    }

    // ---- the test ------------------------------------------------------------------------------------

    /**
     * Sends one message that is not on the chain. It is recorded and not held: it goes where the destination's own records
     * go. The answer says which kind of thing went wrong and nothing the receiver said.
     */
    @PreAuthorize(MAY)
    public TestResult test(UUID id) {
        AuditDestination destination = require(id);
        AuditEvent event = begin(
                "TEST_AUDIT_DESTINATION",
                destination.name(),
                Map.of("id", id.toString(), "address", destination.settings().shownAddress()));
        try (Sender sender = senders.open(destination)) {
            Senders.send(sender, List.of(DestinationMessages.test(clock.instant())));
        } catch (SendException e) {
            audit.fail(event, e.reason() + ": " + e.getMessage());
            return new TestResult(false, e.reason().name(), e.getMessage());
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
            audit.fail(event, "Interrupted");
            return new TestResult(false, SendException.Reason.TIMEOUT.name(), "The test was interrupted.");
        } catch (StalePreviewException e) {
            audit.fail(event, "Changed in the meantime");
            throw e;
        } catch (RuntimeException e) {
            // Its message, or that of a cause, could quote the address.
            audit.fail(event, e.getClass().getSimpleName());
            throw new IllegalStateException(
                    "The test of an audit destination failed: " + e.getClass().getSimpleName());
        }
        audit.succeed(event, 1);
        return new TestResult(true, null, null);
    }

    // ---- checks --------------------------------------------------------------------------------------

    private AuditDestination require(UUID id) {
        return store.find(id).orElseThrow(() -> missing(id));
    }

    private static NotFoundException missing(UUID id) {
        return new NotFoundException("Audit destination", id);
    }

    private AuditDestination requireUnchanged(UUID id, Facts seen) {
        AuditDestination now = store.lock(id).orElseThrow(() -> missing(id));
        SeenState.requireSame(seen, now.facts());
        return now;
    }

    private void requireRefused(AuditDestination destination, long entry) {
        Optional<ChainEntry> refused = refused(next(destination), followers.delivery(follower(destination.id())));
        if (refused.isEmpty() || refused.get().seq() != entry) {
            throw new ConflictException(
                    AuditExportProblems.AUDIT_ENTRY_NOT_REFUSED,
                    "Entry " + entry + " is not the one this destination refuses now, so nothing was left out.");
        }
    }

    /**
     * It is only ever moved back. A place further on would leave out what it does not have yet, and what it was not told is
     * missing.
     */
    private static void requireBehind(AuditDestination destination, ChainState state, long entry) {
        if (entry < state.firstSeq() || entry > destination.cursor()) {
            throw SeenState.stale();
        }
    }

    /** The entry that is next, when the receiver refused it alone and its answer blames what was sent. */
    private static Optional<ChainEntry> refused(Optional<ChainEntry> next, Optional<Delivery> delivery) {
        String error = delivery.map(Delivery::lastError).orElse(null);
        if (error == null || !error.startsWith(DestinationDelivery.REFUSED_ENTRY)) {
            return Optional.empty();
        }
        return next.filter(entry -> error.startsWith(DestinationDelivery.REFUSED_ENTRY + entry.seq() + ":"));
    }

    private void requireRoomFor(String name) {
        requireNoOlderRelease();
        if (store.count() >= MAX) {
            throw new ConflictException(
                    AuditExportProblems.AUDIT_DESTINATION_LIMIT,
                    "There are " + MAX + " audit destinations or more. Delete one first.");
        }
        requireNameFree(name, null);
    }

    /** An older release sends nothing and can note a gap that is none. */
    private void requireNoOlderRelease() {
        String releases = replicas.without(ReplicaRegistry.AUDIT_DESTINATIONS).stream()
                .map(replica -> replica.version() + " on " + replica.host())
                .distinct()
                .sorted()
                .collect(Collectors.joining(", "));
        if (!releases.isEmpty()) {
            throw new ConflictException(
                    AuditExportProblems.AUDIT_DESTINATION_RELEASES_DIFFER,
                    "An older release still runs (" + releases + ") and does not know audit destinations. Finish the"
                            + " upgrade first.");
        }
    }

    private void requireNameFree(String name, UUID except) {
        if (store.isNameTaken(name, except)) {
            throw new ConflictException(
                    AuditExportProblems.DUPLICATE_AUDIT_DESTINATION_NAME,
                    "An audit destination named '" + name + "' already exists.");
        }
    }

    private static String nameOf(Request request) {
        String name = AuditDestinationSettings.tidied(request.name());
        if (name == null || name.length() > MAX_NAME || name.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("name: is needed, with up to " + MAX_NAME + " characters on one line");
        }
        return name;
    }

    private AuditDestinationSettings settingsOf(Request request, AuditDestinationKind kind) {
        if (request.settings() == null) {
            throw new IllegalArgumentException("settings: are needed");
        }
        AuditDestinationSettings settings = request.settings().tidied();
        settings.requireValid(kind);
        addresses.requireAllowed("settings", settings.target());
        return settings.withCertificatesOnly();
    }

    /** The secrets of a request, in the order of their names. */
    private static Map<String, String> given(Request request, AuditDestinationKind kind) {
        Map<String, String> given = new TreeMap<>(request.secrets() == null ? Map.of() : request.secrets());
        given.forEach((name, value) -> {
            if (!kind.secretNames().contains(name)) {
                throw new IllegalArgumentException("secrets: a destination of the kind " + kind + " takes "
                        + (kind.secretNames().isEmpty() ? "none" : "only " + String.join(", ", kind.secretNames())));
            }
            boolean header = !SIGNING_KEY.equals(name) && !PASSWORD.equals(name);
            if (value == null
                    || value.isEmpty()
                    || value.length() > MAX_SECRET
                    || header && !value.chars().allMatch(c -> c > ' ' && c < 0x7f)) {
                throw new IllegalArgumentException("secrets." + name + ": has 1 to " + MAX_SECRET + " characters"
                        + (header ? ", printable and without spaces" : ""));
            }
        });
        return given;
    }

    /**
     * The secrets after a change. The ones that were given for another address or path stay behind, and of two ways to sign in the new
     * one counts.
     */
    private static Map<String, String> combined(
            AuditDestination before,
            AuditDestinationSettings settings,
            Map<String, String> stored,
            Map<String, String> given) {
        boolean elsewhere = given.containsKey(AuditDestination.URL_PATH) || settings.isElsewhere(before.settings());
        Map<String, String> combined = new TreeMap<>(elsewhere ? Map.of() : stored);
        if (given.containsKey(API_KEY)) {
            combined.remove(PASSWORD);
        }
        if (given.containsKey(PASSWORD)) {
            combined.remove(API_KEY);
        }
        combined.putAll(given);
        combined.remove(AuditDestination.URL_PATH, NO_PATH);
        return combined;
    }

    private static Map<String, String> withPath(Map<String, String> secrets, String path) {
        if (path != null) {
            secrets.put(AuditDestination.URL_PATH, path);
        }
        return secrets;
    }

    private static Map<String, String> namesOnly(List<String> names) {
        Map<String, String> secrets = new TreeMap<>();
        names.forEach(name -> secrets.put(name, ""));
        return secrets;
    }

    /** Whether it can sign in with these secrets, which may have the path of its address among them. */
    static boolean isComplete(AuditDestinationKind kind, AuditDestinationSettings settings, Set<String> names) {
        try {
            requireComplete(kind, settings, names);
            return true;
        } catch (IllegalArgumentException _) {
            return false;
        }
    }

    private static void requireComplete(
            AuditDestinationKind kind, AuditDestinationSettings settings, Set<String> names) {
        Set<String> secrets = new TreeSet<>(names);
        secrets.remove(AuditDestination.URL_PATH);
        if (kind != AuditDestinationKind.ELASTIC) {
            for (String name : kind.secretNames()) {
                if (!secrets.contains(name)) {
                    throw new IllegalArgumentException("secrets." + name + ": is needed");
                }
            }
            return;
        }
        if (secrets.size() != 1) {
            throw new IllegalArgumentException("secrets: Elasticsearch needs either an apiKey or a password");
        }
        if (secrets.contains(PASSWORD) != (settings.username() != null)) {
            throw new IllegalArgumentException("settings.username: goes with a password, and not with an API key");
        }
    }

    private static String packed(Map<String, String> secrets) {
        return PackedText.pack(JSON.writeValueAsString(secrets));
    }

    private static Map<String, String> unpacked(String secrets) {
        return JSON.readValue(PackedText.unpack(secrets), new TypeReference<>() {});
    }

    // ---- the audit trail -----------------------------------------------------------------------------

    private AuditEvent begin(String action, String name, Map<String, ?> params) {
        return audit.begin(actors.resolve(), action, TARGET_TYPE, name, null, null, params, false);
    }

    private static Map<String, Object> recorded(Facts facts) {
        return recorded(facts.name(), facts.kind(), facts.enabled(), facts.settings(), Map.of());
    }

    /** All that an approver is shown. */
    private static Map<String, Object> recorded(
            String name,
            AuditDestinationKind kind,
            boolean enabled,
            AuditDestinationSettings settings,
            Map<String, String> secrets) {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("name", name);
        params.put("kind", kind.name());
        params.put("enabled", enabled);
        params.put("address", settings.shownAddress());
        params.put("facility", settings.facility());
        params.put("structuredDataId", settings.structuredDataId());
        params.put("hostname", settings.hostname());
        params.put("index", settings.index());
        params.put("username", settings.username());
        params.put("sourceType", settings.sourceType());
        params.values().removeIf(Objects::isNull);
        params.put("certificates", settings.certificates());
        if (!secrets.isEmpty()) {
            params.put("newSecrets", List.copyOf(secrets.keySet()));
        }
        return params;
    }
}
