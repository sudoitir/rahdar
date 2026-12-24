package io.github.sudoitir.rahdar.kernel.auditfeed;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.sudoitir.rahdar.kernel.audit.AuditGap;
import io.github.sudoitir.rahdar.kernel.audit.AuditPosition;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditRetentionGuard.Purged;
import io.github.sudoitir.rahdar.kernel.plugin.FeatureDescriptor;
import io.github.sudoitir.rahdar.kernel.plugin.FeatureRegistry;
import io.github.sudoitir.rahdar.kernel.plugin.InstalledFeatures;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

/** A feature that follows the trail is waited for like a plugin, and only as long as it is switched on. */
class AuditFollowersTest extends PostgresIntegrationTest {

    private static final Instant AT = Instant.parse("2026-01-02T03:04:05Z");

    private static final Duration WEEK = Duration.ofDays(7);

    @Autowired
    AuditFollowers followers;

    @Autowired
    AuditRetentionGuard guard;

    @Autowired
    AuditDeliveryHealth health;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TransactionTemplate tx;

    private final String feature = "f" + UUID.randomUUID().toString().substring(0, 8);

    @AfterEach
    void clear() {
        followers.unfollow(feature);
        jdbc.update("UPDATE audit_feed_state SET retained_from = NULL");
        jdbc.update("DELETE FROM audit_event WHERE action = 'AUDIT_GAP' AND target_name = ?", feature);
    }

    private void follow(AuditPosition from) {
        tx.executeWithoutResult(_ -> followers.follow(feature, from));
    }

    private static Purged purged(long seq) {
        return new Purged(new AuditPosition(Long.MAX_VALUE / 2, seq), AT.plusSeconds(seq));
    }

    @Test
    void retentionWaitsForItAndTellsItOnceWhatItRemoved() {
        AuditPosition from = new AuditPosition(0, 1);
        follow(from);

        assertThat(guard.plan().floor()).isLessThanOrEqualTo(from);
        guard.recordPurged(List.of(purged(1), purged(2)));
        guard.recordPurged(List.of(purged(3)));

        assertThat(health.receivers())
                .filteredOn(r -> r.pluginId().equals("feature:" + feature))
                .singleElement()
                .satisfies(r -> assertThat(r.behind()).isTrue());
        assertThat(tx.<AuditGap>execute(_ -> followers.takeGap(feature).orElseThrow()))
                .isEqualTo(new AuditGap(3, AT.plusSeconds(1), AT.plusSeconds(3)));
        assertThat(tx.<Boolean>execute(_ -> followers.takeGap(feature).isEmpty()))
                .isTrue();
        assertThat(followers.removedThrough()).contains(AT.plusSeconds(3));
    }

    @Test
    void aPartIsToldOnlyWhatItsFeatureGaveUpAndGoesWithIt() {
        String part = AuditFollowers.part(feature, UUID.randomUUID());
        AuditGap lost = new AuditGap(2, AT, AT.plusSeconds(1));
        tx.executeWithoutResult(_ -> {
            followers.follow(part, new AuditPosition(0, 1));
            followers.name(part, "Part of the test");
        });
        try {
            guard.recordPurged(List.of(purged(1)));
            assertThat(followers.untold(part)).isEmpty();

            tx.executeWithoutResult(_ -> followers.lost(part, lost));
            AuditFollowers.Untold untold = followers.untold(part).orElseThrow();
            tx.executeWithoutResult(_ -> followers.lost(part, lost));

            assertThat(untold.gap()).isEqualTo(lost);
            assertThat(health.receivers())
                    .filteredOn(r -> r.subject().equals("Part of the test"))
                    .singleElement()
                    .satisfies(r -> assertThat(r.behind()).isTrue());
            tx.executeWithoutResult(_ -> followers.told(part, untold));
            assertThat(followers.untold(part))
                    .as("what was lost in the meantime")
                    .hasValueSatisfying(later -> assertThat(later.gap()).isEqualTo(lost));
            assertThat(followers.parts(feature)).containsExactly(part);
        } finally {
            followers.unfollow(part);
            jdbc.update("DELETE FROM audit_event WHERE action = 'AUDIT_GAP' AND target_name = 'Part of the test'");
        }
    }

    @Test
    void whoeverBeginsToFollowIsToldUntilWhenRetentionHasRemovedRecords() {
        assertThat(tx.<Boolean>execute(
                        _ -> followers.follow(feature, AuditPosition.START).isEmpty()))
                .isTrue();
        followers.unfollow(feature);
        guard.recordPurged(List.of(purged(1)));

        assertThat(tx.<Instant>execute(
                        _ -> followers.follow(feature, AuditPosition.START).orElseThrow()))
                .isEqualTo(AT.plusSeconds(1));
    }

    @Test
    void itsPlaceMovesAndAFailurePutsItOff() {
        follow(AuditPosition.START);
        AuditPosition to = new AuditPosition(4294967301L, 9);

        followers.failed(feature, "SomeException");
        assertThat(followers.due(feature)).isFalse();
        assertThat(followers.standing(feature).orElseThrow().failures()).isEqualTo(1);
        tx.executeWithoutResult(_ -> followers.advance(feature, to));

        assertThat(followers.due(feature)).isTrue();
        assertThat(followers.standing(feature).orElseThrow().failures()).isZero();
        assertThat(tx.<AuditPosition>execute(_ -> followers.lock(feature).orElseThrow()))
                .isEqualTo(to);
        assertThatThrownBy(() -> followers.lock(feature))
                .as("without a transaction there is nothing to hold")
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    @Test
    void theBeginningIsBeforeEveryRecordOfThatTimeAndBeforeWhatIsNotCommittedYet() {
        Instant oldest = Instant.now().minusSeconds(3600);
        jdbc.update("INSERT INTO audit_event (ts, action, target_name) VALUES (now(), 'AUDIT_GAP', ?)", feature);

        AuditPosition from = followers.before(oldest);

        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM audit_event WHERE ts >= ? AND (pos_txid, pos_seq) <= (?::text::xid8, ?)",
                        Long.class,
                        Timestamp.from(oldest),
                        Long.toString(from.txid()),
                        from.seq()))
                .isZero();
        AuditPosition empty = followers.before(Instant.now().plusSeconds(3600));
        assertThat(jdbc.queryForObject(
                        "SELECT ?::text::xid8 <= commit_horizon()", Boolean.class, Long.toString(empty.txid())))
                .isTrue();
        assertThat(empty).isGreaterThanOrEqualTo(from);
    }

    @Test
    void theLatestTimeThatRecordsNameIsFound() {
        for (String at : List.of("2026-01-03T00:00:00Z", "2026-01-05T00:00:00Z", "2026-01-04T00:00:00Z")) {
            jdbc.update(
                    "INSERT INTO audit_event (ts, action, target_name, params)"
                            + " VALUES (now(), 'AUDIT_GAP', ?, jsonb_build_object('cutoff', ?::text))",
                    feature,
                    at);
        }

        assertThat(followers.latest(AuditPosition.START, "AUDIT_GAP", feature, "cutoff", WEEK))
                .contains(Instant.parse("2026-01-05T00:00:00Z"));
        assertThat(followers.latest(new AuditPosition(Long.MAX_VALUE, 1), "AUDIT_GAP", feature, "cutoff", WEEK))
                .as("only those behind a place")
                .isEmpty();
        assertThat(followers.latest(AuditPosition.START, "AUDIT_GAP", feature, "other", WEEK))
                .isEmpty();
        assertThat(followers.latest(AuditPosition.START, "OTHER", feature, "cutoff", WEEK))
                .isEmpty();
    }

    private void evidence(String written, String cutoff) {
        jdbc.update(
                "INSERT INTO audit_event (ts, action, target_name, params) VALUES (now() + ?::interval, 'AUDIT_GAP', ?,"
                        + " jsonb_build_object('cutoff', CASE WHEN ? = 'none' THEN 'none'"
                        + " ELSE to_char(now() + nullif(?, 'none')::interval, 'YYYY-MM-DD\"T\"HH24:MI:SSOF') END))",
                written,
                feature,
                cutoff,
                cutoff);
    }

    @Test
    void aRecordThatCannotBeWhatItSaysIsNoEvidence() {
        evidence("0", "-6 days");
        evidence("1 day", "-10 days");
        evidence("0", "none");
        jdbc.execute("ALTER TABLE audit_event DISABLE TRIGGER tg_audit_event_position");
        try {
            jdbc.update(
                    "INSERT INTO audit_event (ts, action, target_name, params, pos_txid, pos_seq) VALUES (now(), 'AUDIT_GAP',"
                            + " ?, jsonb_build_object('cutoff', (now() - interval '9 days')::text),"
                            + " (?::text)::xid8, 1)",
                    feature,
                    Long.toString(followers.givenOut().below() + 1000));
        } finally {
            jdbc.execute("ALTER TABLE audit_event ENABLE TRIGGER tg_audit_event_position");
        }

        assertThat(followers.latest(AuditPosition.START, "AUDIT_GAP", feature, "cutoff", WEEK))
                .isEmpty();

        evidence("0", "-7 days");
        assertThat(followers.latest(AuditPosition.START, "AUDIT_GAP", feature, "cutoff", WEEK))
                .isPresent();
    }

    @Test
    void whatWasCommittedIsAtAPlaceThatWasGivenOutAlsoAfterTheServerStartedAgain() {
        jdbc.update("INSERT INTO audit_event (ts, action, target_name) VALUES (now(), 'AUDIT_GAP', ?)", feature);
        AuditPosition written = jdbc.queryForObject(
                "SELECT pos_txid::text, pos_seq FROM audit_event WHERE target_name = ?",
                (rs, _) -> new AuditPosition(Long.parseLong(rs.getString(1)), rs.getLong(2)),
                feature);

        assertThat(followers.givenOut().includes(written)).isTrue();
        assertThat(followers.givenOut().includes(new AuditPosition(Long.MAX_VALUE, 1)))
                .isFalse();
        tx.executeWithoutResult(status -> {
            // As long as nothing was written since, the counter is still the one of before.
            jdbc.update("UPDATE commit_counter SET server_started = server_started - interval '1 day'");
            assertThat(followers.givenOut().includes(written)).isTrue();
            assertThat(followers.givenOut().includes(new AuditPosition(Long.MAX_VALUE, 1)))
                    .isFalse();
            status.setRollbackOnly();
        });
    }

    @Test
    void aFeatureThatIsSwitchedOffIsForgottenAtTheStartAndOneThatIsOnIsNot() {
        follow(AuditPosition.START);
        FeatureDescriptor descriptor = FeatureDescriptor.builder()
                .id(feature)
                .title(feature)
                .kind(FeatureDescriptor.Kind.FEATURE)
                .build();
        MockEnvironment on = new MockEnvironment();
        MockEnvironment off = new MockEnvironment().withProperty("rahdar.features." + feature + ".enabled", "false");

        startedWith(descriptor, on);
        assertThat(followers.standing(feature)).isPresent();
        startedWith(descriptor, off);
        assertThat(followers.standing(feature)).isEmpty();
    }

    private void startedWith(FeatureDescriptor descriptor, MockEnvironment environment) {
        new AuditFollowers(jdbc, new FeatureRegistry(new InstalledFeatures(List.of(descriptor)), environment, _ -> {}))
                .forgetDisabledFeatures();
    }
}
