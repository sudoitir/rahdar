package io.github.sudoitir.rahdar.feature.auditexport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;

import com.zaxxer.hikari.HikariDataSource;
import io.github.sudoitir.rahdar.feature.auditexport.HandOverAdministration.Standing;
import io.github.sudoitir.rahdar.feature.auditexport.wire.DestinationAddresses;
import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditFeed;
import io.github.sudoitir.rahdar.kernel.audit.AuditHandOver;
import io.github.sudoitir.rahdar.kernel.audit.AuditHold;
import io.github.sudoitir.rahdar.kernel.audit.AuditKeeper;
import io.github.sudoitir.rahdar.kernel.audit.AuditKeeper.Hold;
import io.github.sudoitir.rahdar.kernel.audit.AuditPosition;
import io.github.sudoitir.rahdar.kernel.audit.AuditReceiver;
import io.github.sudoitir.rahdar.kernel.audit.AuditRecord;
import io.github.sudoitir.rahdar.kernel.audit.AuditRetentionHold;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.audit.AuditSwitch;
import io.github.sudoitir.rahdar.kernel.audit.AuditSwitch.AuditChainDifference;
import io.github.sudoitir.rahdar.kernel.audit.AuditSwitch.AuditEffect;
import io.github.sudoitir.rahdar.kernel.audit.AuditSwitch.AuditObstacle;
import io.github.sudoitir.rahdar.kernel.audit.AuditSwitch.AuditOutlook;
import io.github.sudoitir.rahdar.kernel.audit.AuditSwitch.Taking;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditFeedPermissions;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditFeedProblems;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditFollowers;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditHandOvers;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditHandOvers.HandOver;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditReceiverFixtures;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditReceiverFixtures.FakeHandle;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditReceiverFixtures.TestHold;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditReceiverFixtures.TestReceiver;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditReceivers;
import io.github.sudoitir.rahdar.kernel.auditfeed.LegalHold;
import io.github.sudoitir.rahdar.kernel.auditfeed.LegalHolds;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.core.Ids;
import io.github.sudoitir.rahdar.kernel.core.ProblemType;
import io.github.sudoitir.rahdar.kernel.core.StalePreviewException;
import io.github.sudoitir.rahdar.kernel.gate.PolicyOperationTypes;
import io.github.sudoitir.rahdar.kernel.gate.PolicyOperationTypes.Extension;
import io.github.sudoitir.rahdar.kernel.plugin.PluginScopedBeans;
import io.github.sudoitir.rahdar.kernel.plugin.internal.host.PluginHost;
import io.github.sudoitir.rahdar.kernel.security.Actor;
import io.github.sudoitir.rahdar.support.AuditChainFixture;
import io.github.sudoitir.rahdar.support.GateProbe;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import java.sql.Connection;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.LongStream;
import javax.sql.DataSource;
import net.javacrumbs.shedlock.core.LockProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * An installation moves from a plugin that keeps the audit trail to what the product has of its own (ADR-0308): no hold
 * lapses, no record is missing or chained twice, and each destination goes on where it is.
 */
@ExtendWith(OutputCaptureExtension.class)
class AuditHandOverIntegrationTest extends PostgresIntegrationTest {

    private static final String PLUGIN = "acme-audit-keeper";
    private static final String CHANGE = PLUGIN + ":destinations";
    private static final String HOLD = PLUGIN + ":holds";
    private static final String ACTION = "AUDIT_HAND_OVER_TEST";
    private static final String OLD_HOST = "hand-over-old-host";
    private static final String PATH = "path-that-is-a-credential";

    @MockitoSpyBean
    DestinationAddresses addresses;

    @MockitoSpyBean
    PolicyOperationTypes policies;

    @Autowired
    HandOverAdministration administration;

    @Autowired
    AuditSwitch keeperSwitch;

    @Autowired
    AuditChainVerifications verifications;

    @Autowired
    VerificationStore verificationStore;

    @Autowired
    HandOverCopy copy;

    @Autowired
    AuditHandOvers handOvers;

    @Autowired
    ChainStore chainStore;

    @Autowired
    ChainWriter writer;

    @Autowired
    Verifier verifier;

    @Autowired
    AuditChain chain;

    @Autowired
    DestinationStore destinations;

    @Autowired
    AuditFollowers followers;

    @Autowired
    LegalHolds legalHolds;

    @Autowired
    AuditReceivers receivers;

    @Autowired
    PluginHost host;

    @Autowired
    List<PluginScopedBeans> scopedBeans;

    @Autowired
    AuditFeed feed;

    @Autowired
    AuditService audit;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    DataSource dataSource;

    @Autowired
    LockProvider locks;

    private AuditChainFixture fixture;
    private KeeperFixture keeper;
    private FakeHandle handle;
    private AuditPosition begun;
    private UUID role;

    @BeforeEach
    void install() throws Exception {
        fixture = new AuditChainFixture(jdbc, locks);
        jdbc.update("UPDATE rahdar_replica SET state = 'stopped', stopped_at = now()"
                + " WHERE NOT ('audit-hand-over' = ANY (capabilities))");
        AuditReceiverFixtures.installHolder(jdbc, PLUGIN);
        jdbc.update("""
                UPDATE plugin_install SET descriptor = descriptor || jsonb_build_object('requires', '[]'::jsonb, 'permissions',
                    jsonb_build_array(jsonb_build_object('action', ?::text, 'description', 'x', 'scope', 'global'),
                        jsonb_build_object('action', ?::text, 'description', 'x', 'scope', 'global')))
                WHERE id = ?""", CHANGE, HOLD, PLUGIN);
        AuditHandOver handOver = scopedBeans.stream()
                .flatMap(beans -> beans.beansFor(PLUGIN).values().stream())
                .filter(AuditHandOver.class::isInstance)
                .map(AuditHandOver.class::cast)
                .findFirst()
                .orElseThrow();
        begun = jdbc.query(
                "SELECT pos_txid::text::bigint, pos_seq FROM audit_event ORDER BY pos_txid DESC, pos_seq DESC LIMIT 1",
                rs -> rs.next() ? new AuditPosition(rs.getLong(1), rs.getLong(2)) : AuditPosition.START);
        // What is older than the plugin's chain would look removed; the test of that puts something there.
        jdbc.update(
                "DELETE FROM audit_event WHERE (pos_txid, pos_seq) <= (?::text::xid8, ?)",
                Long.toString(begun.txid()),
                begun.seq());
        keeper = new KeeperFixture(dataSource.unwrap(HikariDataSource.class), feed, handOver, begun);
        handle = new FakeHandle(
                PLUGIN,
                true,
                true,
                Map.of(
                        AuditReceiver.class,
                        new TestReceiver(),
                        AuditRetentionHold.class,
                        new TestHold(),
                        AuditKeeper.class,
                        keeper));
        receivers.attach(handle);
        role = UUID.randomUUID();
        jdbc.update("INSERT INTO role (name, id) VALUES ('hand-over-role', ?)", role);
        new GateProbe(jdbc)
                .signIn(AuditExportPermissions.CHAIN, AuditExportPermissions.FORWARD, AuditFeedPermissions.HOLD);
    }

    @AfterEach
    void remove() {
        receivers.detach(handle);
        keeper.close();
        fixture.close();
        jdbc.update("DELETE FROM audit_receiver WHERE plugin_id = ?", PLUGIN);
        jdbc.update("DELETE FROM role_permission WHERE role_id = ?", role);
        jdbc.update("DELETE FROM role WHERE id = ?", role);
        jdbc.update("DELETE FROM rahdar_replica WHERE host = ?", OLD_HOST);
        jdbc.update("DELETE FROM audit_event WHERE action = ? OR target_name = ?", ACTION, PLUGIN);
        AuditReceiverFixtures.removeHolder(jdbc, PLUGIN);
        SecurityContextHolder.clearContext();
    }

    private long record() {
        return audit.begin(Actor.ofSystem(), ACTION, "TEST", "x", null, null, Map.of(), false)
                .getId();
    }

    private void records(int count) {
        for (int i = 0; i < count; i++) {
            record();
        }
    }

    private void pull() {
        while (keeper.pull()) {
            // until it has everything
        }
    }

    private static Hold hold(String reason, Instant releasedAt) {
        return new Hold(
                UUID.randomUUID(),
                reason,
                new AuditHold(null, null, null, null, ACTION, null, null),
                null,
                "erin",
                Instant.parse("2026-03-01T08:00:00Z"),
                null,
                releasedAt == null ? null : "frank",
                releasedAt,
                releasedAt == null ? null : "It is over");
    }

    private AuditOutlook outlook() {
        return keeperSwitch.outlook(Set.of(PLUGIN), false).orElseThrow();
    }

    private List<String> inTheWay() {
        return outlook().obstacles().stream().map(AuditObstacle::code).toList();
    }

    /** As an administrator's request does it once it may run. */
    private void stop(boolean uninstall) {
        Set<String> leaving = Set.of(PLUGIN);
        try (Taking taking = keeperSwitch.begin(leaving, uninstall, true, keeperSwitch.follows(leaving, uninstall))) {
            if (uninstall) {
                host.uninstall(PLUGIN, false, "tester", taking::takeOver);
            } else {
                host.disable(PLUGIN, false, "tester", taking::takeOver);
            }
        }
    }

    private void refused(Runnable change, ProblemType type, String... says) {
        assertThatThrownBy(change::run)
                .isInstanceOfSatisfying(
                        ConflictException.class, e -> assertThat(e.type()).isEqualTo(type))
                .hasMessageContainingAll(says);
    }

    private String status() {
        return jdbc.queryForObject("SELECT status FROM plugin_install WHERE id = ?", String.class, PLUGIN);
    }

    private List<ChainEntry> entries() {
        ChainState state = chainStore.state();
        return chainStore.after(state.firstSeq() - 1, state.headSeq(), 100_000);
    }

    /** Every record since the plugin began and the last purge has an entry, in order, and every hash is right. */
    private void assertComplete() {
        while (writer.appendBatch()) {
            // until all of it is chained
        }
        List<ChainEntry> entries = entries();
        assertThat(entries)
                .extracting(ChainEntry::seq)
                .containsExactlyElementsOf(LongStream.rangeClosed(
                                chainStore.state().firstSeq(),
                                chainStore.state().headSeq())
                        .boxed()
                        .toList());
        assertThat(entries).extracting(ChainEntry::position).doesNotHaveDuplicates();
        Set<Long> chained = new HashSet<>();
        entries.forEach(e -> chained.add(e.eventId()));
        AuditPosition purged = chainStore.state().purgedPosition();
        AuditPosition from = purged.compareTo(begun) > 0 ? purged : begun;
        assertThat(jdbc.queryForList(
                        "SELECT id FROM audit_event WHERE (pos_txid, pos_seq) > (?::text::xid8, ?)",
                        Long.class,
                        Long.toString(from.txid()),
                        from.seq()))
                .isNotEmpty()
                .allSatisfy(id -> assertThat(chained).contains(id));
        VerificationProgress p = verified();
        assertThat(p.finding()).isNull();
        assertThat(p.checkedTo()).isEqualTo(chainStore.state().headSeq());
    }

    private VerificationProgress verified() {
        while (writer.appendBatch()) {
            // until all of it is chained
        }
        VerificationProgress p = verifier.begin();
        while (p.stage() != VerificationProgress.Stage.DONE) {
            p = verifier.step(p, List.of());
        }
        return p;
    }

    /** The product's own chain, from the end of the trail on. */
    private void ownChain(int records) {
        chain.start();
        fixture.skipTheTrail();
        records(records);
        chainAll();
    }

    private void chainAll() {
        while (writer.appendBatch()) {
            // until all of it is chained
        }
    }

    private void begin() {
        administration.start(PLUGIN);
        pull();
        copy.tick();
    }

    private void refusedToSwitch(String... says) {
        refused(() -> stop(false), AuditFeedProblems.AUDIT_HAND_OVER_REFUSED, says);
        assertThat(status()).isEqualTo("active");
    }

    private void insertVerification(VerificationProgress begin) {
        AuditEvent event = audit.begin(
                Actor.ofSystem(), "VERIFY_AUDIT_CHAIN", "AUDIT_CHAIN", "audit-chain", null, null, Map.of(), false);
        verificationStore.add(new Verification(
                Ids.v7(),
                AuditVerificationStatus.RUNNING,
                "x",
                Instant.now(),
                null,
                List.of(),
                begin,
                event.getId(),
                0));
    }

    // ---- the whole way -------------------------------------------------------------------------------

    @Test
    void theProductGoesOnWhereThePluginStopped(CapturedOutput output) {
        jdbc.update("INSERT INTO role_permission (action, role_id) VALUES (?, ?), (?, ?)", CHANGE, role, HOLD, role);
        keeper.destinationsPermission = CHANGE;
        keeper.holdsPermission = HOLD;
        records(12);
        pull();
        UUID on = keeper.destination("splunk", "https://10.1.2.3:8088/" + PATH, true, 5);
        UUID local = keeper.destination("near", "https://127.0.0.1:8088", true, 3);
        UUID off = keeper.destination("off", "https://10.1.2.4:8088", false, 0);
        Hold active = hold("A case", null);
        Hold over = hold("An old case", Instant.parse("2026-04-01T08:00:00Z"));
        keeper.holds.addAll(List.of(active, over));

        Standing started = administration.start(PLUGIN);

        assertThat(started.outlook().effect()).isEqualTo(AuditEffect.SWITCH);
        assertThat(started.outlook().destinations())
                .filteredOn(d -> d.paused())
                .extracting(d -> d.name())
                .containsExactlyInAnyOrder("near", "off");
        assertThat(started.outlook().gains())
                .extracting(g -> g.permission())
                .containsExactlyInAnyOrder(
                        AuditExportPermissions.FORWARD, AuditExportPermissions.CHAIN, AuditFeedPermissions.HOLD);
        assertThat(started.outlook().losses())
                .singleElement()
                .satisfies(l -> assertThat(l.permissions()).containsExactlyInAnyOrder(CHANGE, HOLD));
        assertThat(legalHolds.get(active.id()).active())
                .as("before anything is copied")
                .isTrue();
        assertThat(legalHolds.get(over.id()).active()).isFalse();
        pull();
        copy.tick();
        assertThat(inTheWay()).isEmpty();
        long last = keeper.headSeq();
        String before = keeper.entries(4, 1).getFirst().hash();
        refused(
                () -> keeperSwitch.requireReady(Set.of(PLUGIN), false, false, null),
                AuditFeedProblems.AUDIT_HAND_OVER_UNCONFIRMED,
                "cannot be enabled again");

        stop(false);

        assertThat(status()).isEqualTo("disabled");
        assertThat(chainStore.state().running()).isTrue();
        assertThat(chainStore.state().headSeq()).isGreaterThanOrEqualTo(last);
        assertThat(chainStore.after(4, 5, 1).getFirst().hash()).isEqualTo(before);
        assertThat(destinations.find(on).orElseThrow()).satisfies(d -> {
            assertThat(d.enabled()).isTrue();
            assertThat(d.cursor()).isEqualTo(5);
            assertThat(d.settings().url()).isEqualTo("https://10.1.2.3:8088");
            assertThat(d.settings().sourceType()).as("what its searches go by").isEqualTo("custom:audit");
            assertThat(d.settings().caPem()).as("nothing but the certificate").isEqualTo(KeeperFixture.CA.strip());
        });
        assertThat(destinations.secrets(on)).isEqualTo(Map.of("token", KeeperFixture.TOKEN, "urlPath", "/" + PATH));
        assertThat(destinations.find(local).orElseThrow().enabled()).isFalse();
        assertThat(destinations.find(local).orElseThrow().cursor()).isEqualTo(3);
        assertThat(destinations.find(off).orElseThrow().enabled()).isFalse();
        assertThat(followers.position(AuditDestinations.follower(on))).isPresent();
        assertThat(jdbc.queryForList("SELECT action FROM role_permission WHERE role_id = ?", String.class, role))
                .contains(AuditExportPermissions.FORWARD, AuditExportPermissions.CHAIN, AuditFeedPermissions.HOLD);
        assertThat(keeper.pull()).as("a batch that was on its way").isFalse();
        records(3);
        assertComplete();
        refused(() -> keeperSwitch.requireMayStart(PLUGIN), AuditFeedProblems.AUDIT_HANDED_OVER, "a second time");
        assertThat(keeperSwitch.outlook(Set.of(PLUGIN), true)).isEmpty();
        String start = "UPDATE plugin_install SET status = 'activating' WHERE id = ?";
        assertThatThrownBy(() -> jdbc.update(start, PLUGIN))
                .as("a release that does not know the hand-over")
                .hasMessageContaining("goes on without it");
        assertThat(jdbc.queryForList(
                        "SELECT row_to_json(e)::text FROM audit_event e WHERE target_type IN ('AUDIT_CHAIN', 'PLUGIN')",
                        String.class))
                .anySatisfy(row -> assertThat(row).contains(PLUGIN, "SUCCESS", "firstEntry"))
                .allSatisfy(row -> assertThat(row).doesNotContain(KeeperFixture.TOKEN, PATH));
        assertThat(output.getAll()).doesNotContain(KeeperFixture.TOKEN, PATH);
    }

    @Test
    void whatRunsAtTheSameTimeLosesAndRepeatsNothing() throws Exception {
        records(5);
        pull();
        UUID destination = keeper.destination("splunk", "https://10.1.2.3:8088", false, 0);
        administration.start(PLUGIN);
        AtomicLong purged = new AtomicLong();
        AtomicBoolean done = new AtomicBoolean();
        try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<?>> replicas = new ArrayList<>();
            for (int replica = 0; replica < 2; replica++) {
                replicas.add(threads.submit(() -> repeat(done, this::record)));
                replicas.add(threads.submit(() -> repeat(done, keeper::pull)));
                replicas.add(threads.submit(() -> repeat(done, () -> keeper.send(destination))));
                replicas.add(threads.submit(() -> repeat(done, writer::tick)));
            }
            replicas.add(threads.submit(() -> repeat(done, () -> purgeSent(destination, purged))));
            try {
                Thread.sleep(500);
                for (int tries = 1; !"disabled".equals(status()); tries++) {
                    copy.tick();
                    try {
                        stop(false);
                    } catch (ConflictException e) {
                        assertThat(tries).as(e.getMessage()).isLessThan(10);
                    }
                }
                Thread.sleep(500);
            } finally {
                done.set(true);
            }
            for (Future<?> replica : replicas) {
                replica.get(30, TimeUnit.SECONDS);
            }
        }

        List<Long> sent = keeper.sent.get(destination);
        assertThat(sent)
                .containsExactlyElementsOf(
                        LongStream.rangeClosed(1, sent.size()).boxed().toList());
        assertThat(destinations.find(destination).orElseThrow().cursor()).isEqualTo(sent.size());
        assertThat(chainStore.state().firstSeq())
                .as("nothing but what was purged")
                .isLessThanOrEqualTo(purged.get() + 1);
        assertComplete();
    }

    private void purgeSent(UUID destination, AtomicLong purged) {
        // Only what is copied: a chain that begins again in the middle is younger than its verification can explain.
        long copied = handOvers
                .find(PLUGIN)
                .filter(h -> !h.done())
                .map(HandOver::copiedSeq)
                .orElse(0L);
        List<Long> sent = keeper.sent.getOrDefault(destination, List.of());
        long upTo = Math.min(copied, sent.size() - 20L);
        if (upTo > 0) {
            purged.set(upTo);
            keeper.purge(upTo);
        }
    }

    private static void repeat(AtomicBoolean done, Runnable step) {
        while (!done.get()) {
            step.run();
            try {
                Thread.sleep(2);
            } catch (InterruptedException _) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    // ---- cut off -------------------------------------------------------------------------------------

    @Test
    void whenItIsCutOffAtTheEndThePluginGoesOnAndItWorksAgain() {
        records(4);
        pull();
        UUID id = keeper.destination("splunk", "https://10.1.2.3:8088", true, 2);
        administration.start(PLUGIN);
        pull();
        copy.tick();
        Set<String> leaving = Set.of(PLUGIN);

        assertThatThrownBy(() -> {
                    try (Taking taking = keeperSwitch.begin(leaving, false, true, null)) {
                        host.disable(PLUGIN, false, "tester", plugin -> {
                            taking.takeOver(plugin);
                            throw new IllegalStateException("cut off");
                        });
                    }
                })
                .hasMessage("cut off");

        assertThat(status()).isEqualTo("active");
        assertThat(chainStore.state().headSeq()).isZero();
        assertThat(destinations.count()).isZero();
        assertThat(followers.position(AuditDestinations.follower(id))).isEmpty();
        assertThat(handOvers.find(PLUGIN).orElseThrow().done()).isFalse();
        record();
        assertThat(keeper.pull()).as("it goes on").isTrue();

        copy.tick();
        stop(false);

        assertThat(destinations.find(id).orElseThrow().cursor()).isEqualTo(2);
        assertComplete();
    }

    @Test
    void whenTheRequestStopsBeforeTheHostDoesThePluginGoesOn() {
        records(2);
        pull();
        administration.start(PLUGIN);
        pull();
        copy.tick();

        keeperSwitch.begin(Set.of(PLUGIN), false, true, null).close();

        record();
        assertThat(keeper.pull()).isTrue();
        assertThat(jdbc.queryForObject(
                        "SELECT outcome FROM audit_event WHERE action = 'START_AUDIT_CHAIN' ORDER BY id DESC LIMIT 1",
                        String.class))
                .isEqualTo("FAILURE");
    }

    @Test
    void theCopyGoesOnWhereItWasAndBeginsAgainWhenEntriesWerePurgedMeanwhile() {
        records(8);
        pull();
        administration.start(PLUGIN);
        copy.copyBatch(PLUGIN);
        assertThat(handOvers.find(PLUGIN).orElseThrow().copiedSeq()).isEqualTo(keeper.headSeq());
        records(6);
        pull();
        keeper.purge(keeper.headSeq() - 2);

        copy.tick();

        assertThat(handOvers.find(PLUGIN).orElseThrow()).satisfies(h -> {
            assertThat(h.firstSeq()).isEqualTo(keeper.headSeq() - 1);
            assertThat(h.copiedSeq()).isEqualTo(keeper.headSeq());
            assertThat(h.problem()).isNull();
        });
    }

    // ---- what is in the way --------------------------------------------------------------------------

    @Test
    void aChangedEntryStopsTheCopyAndTheSwitch() {
        records(6);
        pull();
        keeper.tamper(4);
        administration.start(PLUGIN);

        copy.tick();

        assertThat(inTheWay()).contains("copy-stopped");
        refused(() -> stop(false), AuditFeedProblems.AUDIT_HAND_OVER_REFUSED, "Entry 4");
        assertThat(status()).isEqualTo("active");
    }

    @Test
    void itWaitsUntilTheCopyHasCaughtUp() {
        keeper.fill(KeeperOutlooks.LAST_PART + 10);
        administration.start(PLUGIN);

        assertThat(inTheWay()).containsExactly("not-copied-yet");
        refused(() -> stop(false), AuditFeedProblems.AUDIT_HAND_OVER_REFUSED, "still to be copied");
    }

    @Test
    void theChainHereIsReplacedOnlyByOneThatHasItsRecords() {
        chain.start();
        fixture.skipTheTrail();
        records(4);
        while (writer.appendBatch()) {
            // until all of it is chained
        }
        ChainState own = chainStore.state();
        administration.start(PLUGIN);
        records(1);
        pull();
        copy.tick();
        assertThat(outlook().replaces().hash()).isEqualTo(own.headHash());
        assertThat(inTheWay()).isEmpty();

        stop(false);

        assertThat(jdbc.queryForList(
                        "SELECT params::text FROM audit_event WHERE action = 'REPLACE_AUDIT_CHAIN'", String.class))
                .singleElement()
                .satisfies(params -> assertThat(params).contains("replacedHash"));
        assertComplete();
    }

    @Test
    void theChainHereStaysWhenThePluginBeganLater() {
        records(3);
        pull();
        chain.start();
        fixture.skipTheTrail();
        records(3);
        while (writer.appendBatch()) {
            // until all of it is chained
        }
        administration.start(PLUGIN);
        pull();
        keeper.purge(keeper.headSeq() - 1);

        copy.tick();

        assertThat(inTheWay()).contains("chain-not-covered");
        refused(() -> stop(false), AuditFeedProblems.AUDIT_HAND_OVER_REFUSED, "does not have");
    }

    @Test
    void anOlderReplicaKeepsItFromStartingAndFromEnding() {
        jdbc.update(
                "INSERT INTO rahdar_replica (started_at, heartbeat_at, host, version, state, capabilities, id)"
                        + " VALUES (now(), now(), ?, '2026.11.1', 'ready', '{}', ?)",
                OLD_HOST,
                UUID.randomUUID());

        refused(() -> administration.start(PLUGIN), AuditFeedProblems.AUDIT_HAND_OVER_REFUSED, OLD_HOST);

        jdbc.update("DELETE FROM rahdar_replica WHERE host = ?", OLD_HOST);
        administration.start(PLUGIN);
        pull();
        copy.tick();
        jdbc.update(
                "INSERT INTO rahdar_replica (started_at, heartbeat_at, host, version, state, capabilities, id)"
                        + " VALUES (now(), now(), ?, '2026.11.1', 'ready', '{}', ?)",
                OLD_HOST,
                UUID.randomUUID());
        refused(() -> stop(false), AuditFeedProblems.AUDIT_HAND_OVER_REFUSED, OLD_HOST);
    }

    @Test
    void anEmptyChainNeverTakesThePlaceOfOneThatHasWhatTheTrailLost() {
        ownChain(4);
        ChainState own = chainStore.state();
        jdbc.update("DELETE FROM audit_event WHERE id = ?", entries().get(1).eventId());
        administration.start(PLUGIN);
        copy.tick();

        assertThat(inTheWay()).contains("chain-not-covered");
        refusedToSwitch("does not have");

        assertThat(chainStore.state().headHash()).isEqualTo(own.headHash());
    }

    @Test
    void aChainThatLagsTakesThePlaceWhileTheTrailHasTheRest() {
        ownChain(4);
        administration.start(PLUGIN);
        copy.tick();
        assertThat(inTheWay()).isEmpty();

        stop(false);

        assertComplete();
    }

    @Test
    void aRecordThatEndedBeforeThePluginReadItIsCovered() {
        chain.start();
        fixture.skipTheTrail();
        AuditEvent open = audit.begin(Actor.ofSystem(), ACTION, "TEST", "x", null, null, Map.of(), false);
        chainAll();
        audit.succeed(open, 1);
        records(1);
        begin();

        assertThat(inTheWay()).isEmpty();
        stop(false);

        assertComplete();
    }

    enum Forged {
        /** A record that is passed off as something that is compared with nothing. */
        RECORD_AS_GAP,
        ABOUT_ANOTHER_RECORD,
        AT_ANOTHER_TIME,
        NEVER_GIVEN_OUT
    }

    @ParameterizedTest
    @EnumSource
    void aChainThatWouldNotVerifyHereIsNotTaken(Forged forged) {
        records(2);
        pull();
        AuditPosition at = new AuditPosition(begun.txid(), begun.seq());
        AuditPosition later = new AuditPosition(Long.MAX_VALUE / 2, 1);
        Instant ts = Instant.parse("2026-03-01T08:00:00Z");
        String body = "{\"id\":7,\"position\":{\"seq\":%d,\"txid\":%d},\"ts\":\"2026-03-01T08:00:00Z\"}";
        String honest = body.formatted(at.seq(), at.txid());
        switch (forged) {
            case RECORD_AS_GAP -> keeper.forge(AuditChainEntryKind.GAP, null, null, ts, honest);
            case ABOUT_ANOTHER_RECORD -> keeper.forge(AuditChainEntryKind.EVENT, at, 8L, ts, honest);
            case AT_ANOTHER_TIME -> keeper.forge(AuditChainEntryKind.EVENT, at, 7L, ts.plusSeconds(1), honest);
            case NEVER_GIVEN_OUT ->
                keeper.forge(AuditChainEntryKind.EVENT, later, 7L, ts, body.formatted(later.seq(), later.txid()));
        }
        administration.start(PLUGIN);
        copy.tick();

        assertThat(inTheWay()).contains("copy-stopped");
        refusedToSwitch("Entry 3");
    }

    enum Differs {
        /** Every hash is right, and each body says less than the record. */
        LEAVES_OUT_NULLS,
        LACKS_A_RECORD
    }

    /** It can be evidence of tampering, so the chain is taken as it is, but nobody does that unawares. */
    @ParameterizedTest
    @EnumSource
    void whatDiffersFromTheTrailIsShownAcceptedAndKept(Differs differs) {
        records(2);
        pull();
        long overlooked = record();
        if (differs == Differs.LACKS_A_RECORD) {
            keeper.overlooks.add(overlooked);
        } else {
            keeper.omitsNulls = true;
        }
        pull();
        keeper.omitsNulls = false;
        records(2);
        begin();

        assertThat(inTheWay()).isEmpty();
        assertThat(outlook().differences()).as("what differs").isNotNull().satisfies(d -> {
            assertThat(d.count()).isEqualTo(1);
            assertThat(d.entry()).isEqualTo(3);
            assertThat(d.first()).contains("Audit record " + overlooked);
        });

        stop(false);

        assertThat(lastSwitch("outcome")).isEqualTo("SUCCESS");
        assertThat(lastSwitch("outcome_detail::text")).contains("Audit record " + overlooked);
        VerificationProgress p = verified();
        assertThat(p.findings()).as("what was shown is what is found").isEqualTo(1);
        assertThat(p.finding().seq()).isEqualTo(3);
    }

    @Test
    void whatIsAddedIsComparedToo() {
        records(2);
        pull();
        keeper.omitsNulls = true;
        records(1);
        AuditEvent open = audit.begin(Actor.ofSystem(), ACTION, "TEST", "x", null, null, Map.of(), false);
        begin();
        long count = outlook().differences().count();
        long first = outlook().differences().entry();
        copy.tick();
        assertThat(outlook().differences().count())
                .as("the same ones are counted once")
                .isEqualTo(count);
        audit.succeed(open, 1);
        records(3);
        pull();
        copy.tick();

        assertThat(outlook().differences().entry()).isEqualTo(first);
        long shown = outlook().differences().count();
        assertThat(shown).isGreaterThan(count);
        keeper.omitsNulls = false;
        stop(false);
        VerificationProgress p = verified();
        assertThat(shown)
                .as("one more for the record that got its outcome in between")
                .isBetween(p.findings(), p.findings() + 1);
        assertThat(p.finding().seq()).isEqualTo(first);
    }

    @Test
    void aDifferenceThatAppearsAtTheEndStopsTheSwitch() {
        records(2);
        begin();
        assertThat(outlook().differences()).isNull();
        long overlooked = record();
        keeper.overlooks.add(overlooked);
        records(1);
        keeper.whenStopping = this::pull;

        assertThatThrownBy(() -> stop(false)).isInstanceOf(StalePreviewException.class);

        assertThat(status()).isEqualTo("active");
        keeper.whenStopping = () -> {};
        copy.tick();
        assertThat(outlook().differences().first()).contains("Audit record " + overlooked);
    }

    /** The next run finds it at an entry that the one before has seen, when that still was right. */
    @Test
    void anOutcomeThatThePluginNeverChainsIsFoundAlthoughItsEntryIsOld() {
        AuditEvent open = audit.begin(Actor.ofSystem(), ACTION, "TEST", "x", null, null, Map.of(), false);
        records(2);
        begin();
        assertThat(outlook().differences()).isNull();
        keeper.overlooks.add(open.getId());
        audit.succeed(open, 1);
        records(1);
        pull();
        copy.tick();

        assertThat(outlook().differences()).as("what differs").isNotNull().satisfies(d -> {
            assertThat(d.count()).isEqualTo(1);
            assertThat(d.entry()).isEqualTo(1);
            assertThat(d.first()).contains("Audit record " + open.getId());
        });
        records(1);
        pull();
        copy.tick();
        assertThat(outlook().differences().count()).as("it is counted once").isEqualTo(1);

        stop(false);
        assertThat(lastSwitch("outcome_detail::text")).contains("Audit record " + open.getId());
        assertThat(verified().findings()).isEqualTo(1);
    }

    /** The record was compared before and has not moved, but the entry is new. */
    @Test
    void aWrongEntryAboutARecordThatWasComparedBeforeIsFound() {
        long id = record();
        records(2);
        AuditEvent moved = audit.begin(Actor.ofSystem(), ACTION, "TEST", "x", null, null, Map.of(), false);
        AuditPosition free = feed.byId(moved.getId(), 1).getFirst().position();
        audit.succeed(moved, 1);
        begin();
        assertThat(outlook().differences()).isNull();
        forge(id, free, "PENDING", "SUCCESS");
        copy.tick();

        assertThat(outlook().differences()).as("what differs").isNotNull().satisfies(d -> {
            assertThat(d.count()).isEqualTo(1);
            assertThat(d.entry()).isEqualTo(keeper.headSeq());
            assertThat(d.first()).contains("Audit record " + id);
        });
        records(1);
        pull();
        copy.tick();
        assertThat(outlook().differences().count()).as("it is counted once").isEqualTo(1);

        stop(false);
        assertThat(verified().findings()).isEqualTo(1);
    }

    @Test
    void anOutcomeThatIsChainedLateAndWrongIsFoundToo() {
        AuditEvent open = audit.begin(Actor.ofSystem(), ACTION, "TEST", "x", null, null, Map.of(), false);
        records(1);
        begin();
        keeper.overlooks.add(open.getId());
        audit.succeed(open, 1);
        records(1);
        pull();
        copy.tick();
        assertThat(outlook().differences().count()).isEqualTo(1);
        forge(open.getId(), feed.byId(open.getId(), 1).getFirst().position(), "SUCCESS", "FAILED");
        copy.tick();

        assertThat(outlook().differences().count()).isEqualTo(2);
        stop(false);
        assertThat(verified().finding().eventId()).isEqualTo(open.getId());
    }

    /** An entry with an outcome that the trail does not have. */
    private void forge(long id, AuditPosition at, String outcome, String says) {
        AuditRecord record = feed.byId(id, 1).getFirst();
        String place = "{\"seq\":%d,\"txid\":%d}";
        String body = Canonical.of(record)
                .replace(
                        place.formatted(
                                record.position().seq(), record.position().txid()),
                        place.formatted(at.seq(), at.txid()))
                .replace("\"" + outcome + "\"", "\"" + says + "\"");
        assertThat(body).contains("\"outcome\":\"" + says + "\"");
        keeper.forge(AuditChainEntryKind.EVENT, at, id, record.ts(), body);
    }

    @Test
    void aRecordThatIsDeletedBetweenTwoRunsIsFound() {
        AuditEvent open = audit.begin(Actor.ofSystem(), ACTION, "TEST", "x", null, null, Map.of(), false);
        long deleted = record();
        records(1);
        begin();
        assertThat(outlook().differences()).isNull();
        jdbc.update("DELETE FROM audit_event WHERE id = ?", deleted);
        audit.succeed(open, 1);
        pull();
        copy.tick();

        assertThat(outlook().differences())
                .as("what differs")
                .isNotNull()
                .satisfies(d -> assertThat(d.first()).contains("Audit record " + deleted));
    }

    @Test
    void anotherKindOfDifferenceIsAskedForAgainHoweverFewThereAre() {
        keeper.omitsNulls = true;
        records(5);
        pull();
        keeper.omitsNulls = false;
        begin();
        assertThat(outlook().differences().count()).isEqualTo(5);
        keeper.overlooks.addAll(List.of(record(), record()));
        records(1);
        keeper.whenStopping = this::pull;

        assertThatThrownBy(() -> stop(false)).isInstanceOf(StalePreviewException.class);

        assertThat(status()).isEqualTo("active");
        keeper.whenStopping = () -> {};
        copy.tick();
        assertThat(outlook().differences().count()).isEqualTo(7);
        assertThat(outlook().differences().kinds())
                .extracting(AuditChainDifference::code)
                .containsExactly("RECORD_CHANGED", "RECORD_NOT_CHAINED");
    }

    private String lastSwitch(String column) {
        return jdbc.queryForObject(
                "SELECT " + column + " FROM audit_event WHERE action = 'START_AUDIT_CHAIN' ORDER BY id DESC LIMIT 1",
                String.class);
    }

    @Test
    void aChainThatBeganLaterIsNotTakenWhileOlderRecordsWouldLookRemoved() {
        records(3);
        pull();
        administration.start(PLUGIN);
        records(4);
        pull();
        // Before any of it was copied, so the copy begins there.
        keeper.purge(keeper.headSeq() - 2);
        copy.tick();
        copy.tick();

        assertThat(inTheWay()).contains("chain-too-young");
        refusedToSwitch("Older audit records", "give up");

        jdbc.update(
                "DELETE FROM audit_event WHERE (pos_txid, pos_seq) <= (?::text::xid8, ?)",
                Long.toString(handOvers.find(PLUGIN).orElseThrow().purged().txid()),
                handOvers.find(PLUGIN).orElseThrow().purged().seq());
        stop(false);
        assertComplete();
    }

    @Test
    void aChainThatBeganTooLateIsNamedBeforeTheStart() {
        records(3);
        keeper.beginAt(newest());
        records(2);
        pull();

        assertThat(administration.list().getFirst().outlook().obstacles()).anySatisfy(o -> {
            assertThat(o.code()).isEqualTo("chain-too-young");
            assertThat(o.message()).contains("Older audit records", "uninstall");
        });
    }

    private AuditPosition newest() {
        return jdbc.queryForObject(
                "SELECT pos_txid::text::bigint, pos_seq FROM audit_event ORDER BY pos_txid DESC, pos_seq DESC LIMIT 1",
                (rs, _) -> new AuditPosition(rs.getLong(1), rs.getLong(2)));
    }

    @Test
    void twoDestinationsWithOneNameAreNamedBeforehand() {
        keeper.destination("splunk", "https://10.1.2.3:8088", true, 0);
        keeper.destination("splunk", "https://10.1.2.4:8088", true, 0);

        assertThat(inTheWayAtTheStart()).contains("destination-refused");
        refused(() -> administration.start(PLUGIN), AuditFeedProblems.AUDIT_HAND_OVER_REFUSED, "splunk");
    }

    private List<String> inTheWayAtTheStart() {
        return administration.list().getFirst().outlook().obstacles().stream()
                .map(AuditObstacle::code)
                .toList();
    }

    @Test
    void whatReadsTheChainIsNamedAndNothingIsChanged() throws Exception {
        records(2);
        pull();
        begin();
        try (Connection backup = dataSource.getConnection()) {
            backup.setAutoCommit(false);
            try (var statement = backup.createStatement()) {
                statement.execute("SELECT 1 FROM audit_chain_entry LIMIT 1");
            }

            refusedToSwitch("database backup");

            assertThat(lastError()).contains("database backup").doesNotContain("audit_chain_entry");
            backup.rollback();
        }
        assertThat(keeper.pull()).as("it goes on").isTrue();
    }

    private String lastError() {
        return jdbc.queryForObject(
                "SELECT error FROM audit_event WHERE action = 'START_AUDIT_CHAIN' ORDER BY id DESC LIMIT 1",
                String.class);
    }

    @Test
    void whatIsWaitedForIsNamedAsWhatItIs() throws Exception {
        records(2);
        pull();
        begin();
        try (Connection adding = dataSource.getConnection()) {
            adding.setAutoCommit(false);
            try (var statement = adding.createStatement()) {
                statement.execute("SELECT 1 FROM audit_chain FOR UPDATE");
            }

            refusedToSwitch("the state of the audit chain");

            assertThat(lastError()).doesNotContain("backup");
            adding.rollback();
        }
    }

    /** A release that does not know the copy purges the plugin and with it the hand-over. */
    @Test
    void aCopyThatNobodyWaitsForIsDeleted() {
        records(2);
        begin();
        handOvers.delete(PLUGIN);

        copy.tick();

        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit_chain_incoming", Long.class))
                .isZero();
    }

    /** A name server that does not answer would hold them for as long. */
    @Test
    void noAddressIsLookedUpUnderTheLocks() {
        keeper.destination("splunk", "https://10.1.2.3:8088", true, 0);
        records(2);
        begin();
        AtomicBoolean locked = new AtomicBoolean();
        doAnswer(asked -> {
                    if (TransactionSynchronizationManager.isActualTransactionActive()) {
                        locked.set(true);
                    }
                    return asked.callRealMethod();
                })
                .when(addresses)
                .hindrance(any());

        stop(false);

        assertThat(status()).isEqualTo("disabled");
        assertThat(locked).isFalse();
    }

    // ---- between what was seen and what happens --------------------------------------------------------

    /** The approval provider needs the plugin, so the host stops it first, and that changes who decides. */
    @Test
    void whatTheSameRequestStoppedIsNoReasonToRefuse() {
        keeper.operationTypes = Map.of(PLUGIN + ".delete", "audit-destination.delete");
        records(2);
        begin();
        Set<String> leaving = new LinkedHashSet<>(List.of(PLUGIN, "acme-gate"));
        doReturn(Optional.of("acme-gate")).when(policies).decidingPlugin();

        try (Taking taking = keeperSwitch.begin(leaving, false, true, keeperSwitch.follows(leaving, false))) {
            doReturn(Optional.empty()).when(policies).decidingPlugin();
            doReturn(List.of(new Extension(
                            UUID.randomUUID(), "Taken over", List.of("audit-destination.delete"), List.of())))
                    .when(policies)
                    .plan(any());
            doReturn(List.of()).when(policies).extend(any(), any(), any());
            host.disable(PLUGIN, false, "tester", taking::takeOver);
        }

        assertThat(status()).isEqualTo("disabled");
        assertComplete();
    }

    @Test
    void whatChangedIsNoticedBeforeAnythingIsDisabled() {
        records(2);
        begin();
        Set<String> leaving = Set.of(PLUGIN);
        String seen = keeperSwitch.follows(leaving, false);
        keeper.whenStopping = () -> keeper.destination("new", "https://10.1.2.4:8088", true, 0);

        assertThatThrownBy(() -> keeperSwitch.begin(leaving, false, true, seen).close())
                .isInstanceOf(StalePreviewException.class);
    }

    enum Changed {
        DESTINATION_ADDED,
        SOURCE_TYPE,
        CERTIFICATES,
        ALERT_CHANNELS,
        ROLE_GAINS,
        ROLE_LOSES
    }

    @ParameterizedTest
    @EnumSource
    void whatChangesWhileThePluginStopsStopsTheSwitch(Changed changed) {
        keeper.destinationsPermission = CHANGE;
        keeper.destination("splunk", "https://10.1.2.3:8088", true, 0);
        records(2);
        pull();
        begin();
        keeper.whenStopping = () -> {
            switch (changed) {
                case DESTINATION_ADDED -> keeper.destination("new", "https://10.1.2.4:8088", true, 0);
                case SOURCE_TYPE -> keeper.sourceType = "custom:other";
                case CERTIFICATES -> keeper.caPem = "";
                case ALERT_CHANNELS -> keeper.alertChannels = List.of("on-call", "security");
                case ROLE_GAINS ->
                    jdbc.update("INSERT INTO role_permission (action, role_id) VALUES (?, ?)", CHANGE, role);
                case ROLE_LOSES ->
                    jdbc.update("INSERT INTO role_permission (action, role_id) VALUES (?, ?)", HOLD, role);
            }
        };

        assertThatThrownBy(() -> stop(false)).isInstanceOf(StalePreviewException.class);

        assertThat(status()).isEqualTo("active");
        assertThat(chainStore.state().headSeq()).isZero();
    }

    @Test
    void aPermissionThatThePluginNamesOnlyAtTheEndGivesNobodyAnything() {
        jdbc.update("INSERT INTO role_permission (action, role_id) VALUES ('cluster:read', ?)", role);
        records(2);
        pull();
        begin();
        keeper.whenStopping = () -> keeper.destinationsPermission = "cluster:read";

        refusedToSwitch("cluster:read");

        assertThat(jdbc.queryForList("SELECT action FROM role_permission WHERE role_id = ?", String.class, role))
                .containsExactly("cluster:read");
    }

    @Test
    void aVerificationThatBeginsWhileThePluginStandsStillStopsTheSwitch() {
        ownChain(3);
        begin();
        keeper.whenStopping = () -> insertVerification(verifier.begin());

        refusedToSwitch("being verified");

        keeper.whenStopping = () -> {};
        verifications.tick();
        assertThat(verificationStore
                        .get(verifications.list(null, 1).data().getFirst().id())
                        .orElseThrow()
                        .progress()
                        .trailCompared())
                .as("the chain it began on is still there")
                .isTrue();
    }

    /** A release that does not take the lock can add one that late. */
    @Test
    void aVerificationThatBeganOnTheChainThatWasReplacedIsCancelled() {
        ownChain(3);
        VerificationProgress old = verifier.begin();
        records(1);
        begin();
        stop(false);
        insertVerification(old);

        verifications.tick();

        assertThat(verifications.list(null, 1).data().getFirst().status()).isEqualTo(AuditVerificationStatus.CANCELLED);
    }

    @Test
    void whenThePluginDiesWhileItStandsStillNothingIsTaken() {
        records(2);
        pull();
        begin();
        Set<String> leaving = Set.of(PLUGIN);

        refused(
                () -> {
                    try (Taking taking = keeperSwitch.begin(leaving, false, true, null)) {
                        host.disable(PLUGIN, false, "tester", plugin -> {
                            taking.takeOver(plugin);
                            keeper.dieWhileStopped();
                        });
                    }
                },
                AuditFeedProblems.AUDIT_HAND_OVER_REFUSED,
                "nothing was changed");

        assertThat(status()).isEqualTo("active");
        assertThat(chainStore.state().headSeq()).isZero();
    }

    @Test
    void whenNobodyKnowsWhetherItWasCommittedThatIsWhatIsRecorded() {
        records(2);
        pull();
        begin();
        Set<String> leaving = Set.of(PLUGIN);

        assertThatThrownBy(() -> {
                    try (Taking taking = keeperSwitch.begin(leaving, false, true, null)) {
                        host.disable(PLUGIN, false, "tester", plugin -> {
                            taking.takeOver(plugin);
                            int backend = jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
                            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                                @Override
                                public void beforeCompletion() {
                                    keeper.kill(backend);
                                }
                            });
                        });
                    }
                })
                .isInstanceOf(RuntimeException.class);

        assertThat(
                        jdbc.queryForMap(
                                "SELECT outcome, error FROM audit_event WHERE action = 'START_AUDIT_CHAIN' ORDER BY id DESC LIMIT 1"))
                .containsEntry("outcome", "IN_DOUBT")
                .extractingByKey("error")
                .asString()
                .contains("not known");
    }

    @Test
    void aDestinationWithoutItsCredentialsArrivesPausedAndIsNamed() {
        UUID id = keeper.destination("splunk", "https://10.1.2.3:8088", true, 0);
        keeper.credentials = Map.of("token", "");
        records(2);
        pull();
        begin();

        stop(false);

        assertThat(destinations.find(id).orElseThrow().enabled()).isFalse();
        assertThat(jdbc.queryForObject(
                        "SELECT outcome_detail::text FROM audit_event WHERE action = 'START_AUDIT_CHAIN' ORDER BY id DESC LIMIT 1",
                        String.class))
                .contains("splunk");
    }

    // ---- approvals -----------------------------------------------------------------------------------

    /** Otherwise nobody would be asked any more who has to be asked today. */
    @Test
    void aPolicyThatNamesAnOperationOfThePluginAsksForTheSameOneHere() {
        keeper.operationTypes = Map.of(PLUGIN + ".delete", "audit-destination.delete");
        UUID policy = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO approval_policy_version (min_count, version, ttl_seconds, tolerance_pct, name, created_by_username,
                    types, traits, environment_ids, cluster_ids, policy_id, mfa_required)
                VALUES (0, 1, 3600, 0, 'Two people', 'erin', ARRAY[?], '{}', '{}', '{}', ?, false)""", PLUGIN + ".delete", policy);
        try {
            records(2);
            pull();
            administration.start(PLUGIN);
            pull();
            copy.tick();
            assertThat(outlook().policies()).singleElement().satisfies(p -> {
                assertThat(p.policy()).isEqualTo("Two people");
                assertThat(p.added()).containsExactly("audit-destination.delete");
            });

            stop(false);

            assertThat(jdbc.queryForObject(
                            "SELECT array_to_string(types, ' ') FROM approval_policy_version WHERE policy_id = ?"
                                    + " ORDER BY version DESC LIMIT 1",
                            String.class,
                            policy))
                    .isEqualTo(PLUGIN + ".delete audit-destination.delete");
        } finally {
            jdbc.execute("TRUNCATE approval_policy_version");
        }
    }

    /** Its other condition is not about names: the operation here can have another trait than the plugin's had. */
    @Test
    void aPolicyThatAlsoAsksForATraitIsNamed() {
        keeper.operationTypes = Map.of(PLUGIN + ".delete", "audit-destination.delete");
        jdbc.update("""
                INSERT INTO approval_policy_version (min_count, version, ttl_seconds, tolerance_pct, name, created_by_username,
                    types, traits, environment_ids, cluster_ids, policy_id, mfa_required)
                VALUES (0, 1, 3600, 0, 'Any removal', 'erin', '{}', ARRAY['DESTRUCTIVE'], '{}', '{}', ?, false)""", UUID.randomUUID());
        try {
            records(1);
            begin();

            assertThat(outlook().policies()).singleElement().satisfies(p -> {
                assertThat(p.added()).isEmpty();
                assertThat(p.onlyWith()).containsExactly("DESTRUCTIVE");
            });
            stop(false);

            assertThat(jdbc.queryForObject("SELECT count(*) FROM approval_policy_version", Long.class))
                    .isEqualTo(1);
        } finally {
            jdbc.execute("TRUNCATE approval_policy_version");
        }
    }

    @Test
    void whatChangedSinceItWasShownIsShownAgain() {
        records(2);
        pull();
        administration.start(PLUGIN);
        pull();
        copy.tick();
        String seen = keeperSwitch.follows(Set.of(PLUGIN), false);
        keeper.destination("new", "https://10.1.2.3:8088", true, 0);

        assertThatThrownBy(() -> keeperSwitch.begin(Set.of(PLUGIN), false, true, seen))
                .isInstanceOf(StalePreviewException.class);
    }

    @Test
    void aPermissionThatIsNotThePluginsOwnGivesNobodyAnything() {
        keeper.destinationsPermission = "cluster:read";

        refused(() -> administration.start(PLUGIN), AuditFeedProblems.AUDIT_HAND_OVER_REFUSED, "cluster:read");
    }

    // ---- without a hand-over -------------------------------------------------------------------------

    @Test
    void uninstallingKeepsTheHoldsAndNothingElse() {
        Hold active = hold("A case", null);
        keeper.holds.add(active);
        assertThat(keeperSwitch.outlook(Set.of(PLUGIN), true).orElseThrow().effect())
                .isEqualTo(AuditEffect.KEEP_HOLDS);

        stop(true);

        assertThat(legalHolds.get(active.id()).active()).isTrue();
        assertThat(chainStore.state().headSeq()).isZero();
        assertThat(status()).isEqualTo("uninstalled");
    }

    @Test
    void whatCannotBeAskedLeavesEverythingHeld() {
        receivers.detach(handle);
        jdbc.update("UPDATE plugin_install SET status = 'failed' WHERE id = ?", PLUGIN);
        Instant before = Instant.now();
        assertThat(keeperSwitch.outlook(Set.of(PLUGIN), true).orElseThrow().activeHolds())
                .isNull();

        stop(true);

        assertThat(legalHolds.list(true, null, 10).data())
                .singleElement()
                .extracting(LegalHold::records)
                .satisfies(held -> {
                    assertThat(held.from()).isNull();
                    assertThat(held.to()).isAfterOrEqualTo(before.minus(Duration.ofSeconds(1)));
                    assertThat(held.action()).isNull();
                });
    }

    /** Safe mode, a start that failed on this replica, or a replica that is starting: the row says active, and nothing runs. */
    @Test
    void whatDoesNotRunHereLeavesEverythingHeldAlsoWhenItIsActive() {
        receivers.detach(handle);

        stop(true);

        assertThat(status()).isEqualTo("uninstalled");
        assertThat(legalHolds.list(true, null, 10).data()).hasSize(1);
    }

    @Test
    void whatRunsHereAndCannotHandOverEndsItsHoldsAsBefore() throws Exception {
        receivers.detach(handle);
        handle = new FakeHandle(
                PLUGIN,
                true,
                true,
                Map.of(AuditReceiver.class, new TestReceiver(), AuditRetentionHold.class, new TestHold()));
        receivers.attach(handle);

        assertThat(keeperSwitch.outlook(Set.of(PLUGIN), true)).isEmpty();
    }

    private static final AuditHold EVERYTHING = new AuditHold(null, null, null, null, null, null, null);

    private static Hold unlimited(Instant releasedAt) {
        return covering(hold("Keep all of it", null), EVERYTHING, releasedAt);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aHoldWithoutAnyLimitIsKeptForWhatComesLaterToo(boolean handedOver) {
        Hold active = unlimited(null);
        Hold released = unlimited(Instant.parse("2026-04-01T08:00:00Z"));
        keeper.holds.addAll(List.of(active, released));
        records(2);
        if (handedOver) {
            begin();
            Hold later = unlimited(null);
            keeper.holds.add(later);
            copy.tick();
            assertThat(legalHolds.get(later.id()).active()).isTrue();
            assertThat(handOvers.find(PLUGIN).orElseThrow().problem()).isNull();
        }
        stop(!handedOver);

        assertThat(legalHolds.get(active.id()).active()).isTrue();
        assertThat(legalHolds.get(active.id()).records().to()).as("no end").isNull();
        assertThat(legalHolds.get(active.id()).records().from()).isBefore(Instant.parse("2000-01-01T00:00:00Z"));
        assertThat(legalHolds.get(released.id()).active()).isFalse();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aHoldThatSelectsNothingIsLeftOutAndNamed(boolean handedOver) {
        Hold empty = covering(
                hold("Nothing", null),
                new AuditHold(
                        Instant.parse("2026-04-02T00:00:00Z"),
                        Instant.parse("2026-04-01T00:00:00Z"),
                        null,
                        null,
                        null,
                        null,
                        null),
                null);
        keeper.holds.add(empty);
        records(2);
        if (handedOver) {
            begin();
        }
        assertThat(keeperSwitch
                        .outlook(Set.of(PLUGIN), !handedOver)
                        .orElseThrow()
                        .notCarried())
                .anySatisfy(what -> assertThat(what).contains(empty.id().toString()));

        stop(!handedOver);

        assertThat(legalHolds.list(true, null, 10).data()).isEmpty();
    }

    @Test
    void aHoldThatCannotBeKeptIsNamedBeforehandAndStopsNoCopy() {
        Hold good = hold("A case", null);
        Hold bad = new Hold(UUID.randomUUID(), "x", good.records(), null, "erin", null, null, null, null, null);
        keeper.holds.addAll(List.of(bad, good));
        records(2);
        assertThat(inTheWayAtTheStart()).contains("hold-refused");
        refused(
                () -> administration.start(PLUGIN),
                AuditFeedProblems.AUDIT_HAND_OVER_REFUSED,
                bad.id().toString());
        assertThat(keeperSwitch.outlook(Set.of(PLUGIN), true).orElseThrow().obstacles())
                .extracting(AuditObstacle::code)
                .contains("hold-refused");

        keeper.holds.remove(bad);
        administration.start(PLUGIN);
        keeper.holds.add(bad);
        pull();
        copy.tick();

        assertThat(handOvers.find(PLUGIN).orElseThrow().copiedSeq()).isEqualTo(keeper.headSeq());
        assertThat(inTheWay()).containsExactly("hold-refused");
        refusedToSwitch(bad.id().toString());
    }

    @Test
    void aHoldThatCoversSomethingElseNowIsKeptAsItWasAndAsItIs() {
        Hold hold = hold("A case", null);
        keeper.holds.add(hold);
        administration.start(PLUGIN);
        AuditHold wider = new AuditHold(null, null, null, null, null, "TEST", null);
        keeper.holds.set(0, covering(hold, wider, null));

        copy.tick();
        copy.tick();

        assertThat(legalHolds.list(true, null, 10).data())
                .extracting(LegalHold::records)
                .containsExactlyInAnyOrder(hold.records(), wider);

        keeper.holds.set(0, covering(hold, wider, Instant.parse("2026-04-01T08:00:00Z")));
        copy.tick();

        assertThat(legalHolds.list(true, null, 10).data()).isEmpty();
    }

    private static Hold covering(Hold hold, AuditHold records, Instant releasedAt) {
        return new Hold(
                hold.id(),
                hold.reason(),
                records,
                hold.placedById(),
                hold.placedBy(),
                hold.placedAt(),
                null,
                releasedAt == null ? null : "frank",
                releasedAt,
                releasedAt == null ? null : "It is over");
    }

    @Test
    void aPluginWhoseDataWasPurgedCanBeInstalledAgain() {
        records(2);
        pull();
        begin();
        stop(false);
        host.uninstall(PLUGIN, false, "tester");

        host.purge(PLUGIN, "tester");

        assertThat(handOvers.find(PLUGIN)).isEmpty();
        jdbc.update("DELETE FROM plugin_artifact WHERE sha256 = ?", "audit-holder-" + PLUGIN);
        AuditReceiverFixtures.installHolder(jdbc, PLUGIN);
        assertThat(status()).isEqualTo("active");
    }

    @Test
    void disablingWithoutAHandOverIsAPause() {
        assertThat(outlook().effect()).isEqualTo(AuditEffect.PAUSE);

        stop(false);

        keeperSwitch.requireMayStart(PLUGIN);
        assertThat(legalHolds.list(true, null, 10).data()).isEmpty();
    }

    @Test
    void givingUpKeepsTheHoldsAndAHoldReleasedHereStaysReleased() {
        Hold active = hold("A case", null);
        Hold released = hold("Another case", null);
        keeper.holds.addAll(List.of(active, released));
        records(3);
        pull();
        administration.start(PLUGIN);
        jdbc.update(
                "INSERT INTO audit_legal_hold_release (released_at, hold_id, released_by_username, reason) VALUES (now(), ?, 'x', 'x')",
                released.id());
        copy.tick();
        assertThat(legalHolds.get(released.id()).active()).isFalse();

        administration.giveUp(PLUGIN);

        assertThat(handOvers.find(PLUGIN)).isEmpty();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit_chain_incoming", Long.class))
                .isZero();
        assertThat(legalHolds.get(active.id()).active()).isTrue();
        administration.start(PLUGIN);
        pull();
        copy.tick();
        assertThat(inTheWay()).isEmpty();
    }

    @Test
    void nobodyDoesAnythingWithoutAllThreePermissions() {
        new GateProbe(jdbc).signIn(AuditExportPermissions.CHAIN, AuditExportPermissions.FORWARD);

        assertThatThrownBy(() -> administration.list()).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> administration.start(PLUGIN)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> administration.giveUp(PLUGIN)).isInstanceOf(AccessDeniedException.class);
    }

    // ---- size ----------------------------------------------------------------------------------------

    /** Run by hand: {@code -Dhand-over.entries=2000000}. */
    @Test
    @EnabledIfSystemProperty(named = "hand-over.entries", matches = "\\d+")
    void aLargeChain() {
        int entries = Integer.getInteger("hand-over.entries");
        keeper.fill(entries);
        Instant purged = KeeperFixture.FILLED_AT.plus(Duration.ofDays(1));
        jdbc.update("UPDATE audit_feed_state SET retained_from = ?", Timestamp.from(purged));
        audit.succeed(
                audit.begin(
                        Actor.ofSystem(),
                        "PURGE_STORE",
                        "STORE",
                        "audit",
                        null,
                        null,
                        Map.of("cutoff", purged.toString()),
                        false),
                1);
        administration.start(PLUGIN);
        long began = System.nanoTime();
        long slowest = 0;
        while (!inTheWay().isEmpty()) {
            copy.tick();
            long asked = System.nanoTime();
            record();
            slowest = Math.max(slowest, System.nanoTime() - asked);
        }
        Duration copied = Duration.ofNanos(System.nanoTime() - began);
        long bytes = jdbc.queryForObject("SELECT pg_total_relation_size('audit_chain_incoming')", Long.class);
        long switching = System.nanoTime();

        stop(false);

        System.out.printf(
                "hand-over entries=%d copied=%s slowest-record=%dms bytes=%d switch=%dms%n",
                entries,
                copied,
                Duration.ofNanos(slowest).toMillis(),
                bytes,
                Duration.ofNanos(System.nanoTime() - switching).toMillis());
        assertThat(chainStore.state().headSeq()).isGreaterThanOrEqualTo(entries);
        VerificationProgress p = verified();
        assertThat(Verification.verdict(p)).isEqualTo(AuditVerificationStatus.VERIFIED_WITHIN_RETENTION);
        assertThat(p.removed()).isEqualTo(entries);
    }
}
