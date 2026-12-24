package io.github.sudoitir.rahdar.feature.auditexport;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.kernel.audit.AuditPosition;
import io.github.sudoitir.rahdar.kernel.audit.AuditRecord;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

/**
 * The text and the hash of an entry, against entries that were computed once and are kept as a file. Chains exist with
 * hashes like these, so a change here means that none of them can be verified any more: the file is never made again.
 */
class CanonicalTest {

    private static final String PARAMS =
            "{\"b\": 2, \"a\": {\"z\": 1.50, \"y\": [3, {\"d\": null, \"c\": true}]}, \"big\": 12345678901234567890, \"n\": 1000}";

    private record Vector(long seq, AuditChainEntryKind kind, String hash, String body) {}

    private static List<Vector> vectors;

    @BeforeAll
    static void read() throws IOException {
        vectors = new ClassPathResource("auditexport/chain-vectors.tsv")
                .getContentAsString(StandardCharsets.UTF_8)
                .lines()
                .map(line -> line.split("\t"))
                .map(f -> new Vector(Long.parseLong(f[0]), AuditChainEntryKind.valueOf(f[1]), f[2], f[3]))
                .toList();
    }

    private static UUID id(int last) {
        return UUID.fromString("00000000-0000-7000-8000-00000000000" + last);
    }

    private static AuditRecord deletion(String outcome, String error, Long count, String detail, AuditPosition at) {
        return new AuditRecord(
                41,
                Instant.parse("2026-03-04T05:06:07.123456Z"),
                "DELETE_QUEUE",
                "SUBSCRIPTION",
                "orders.new",
                id(1),
                "example-cluster",
                id(2),
                "alice",
                outcome,
                error,
                count,
                "req-1",
                PARAMS,
                "192.0.2.7",
                id(3),
                false,
                detail,
                null,
                at);
    }

    private static AuditRecord signIn() {
        return new AuditRecord(
                42,
                Instant.parse("2026-03-04T05:06:08Z"),
                "LOGIN",
                null,
                null,
                null,
                null,
                null,
                "Zoë 🙂 \\ \n/",
                "SUCCESS",
                null,
                0L,
                null,
                null,
                null,
                null,
                true,
                null,
                41L,
                new AuditPosition(4294967303L, 10));
    }

    @Test
    void everyEntryHasTheTextAndTheHashItAlwaysHad() {
        Map<String, Object> unknown = new HashMap<>();
        unknown.put("count", null);
        unknown.put("from", "2026-03-04T05:06:08Z");
        unknown.put("to", "2026-04-01T00:00:00Z");
        List<String> bodies = List.of(
                Canonical.json(Map.of("count", 3L, "from", "2026-01-01T00:00:00Z", "to", "2026-01-02T00:00:00Z")),
                Canonical.of(deletion("PENDING", null, null, null, new AuditPosition(4294967301L, 7))),
                Canonical.of(deletion(
                        "FAILURE",
                        "Node \"b\" said no",
                        2L,
                        "{\"nodes\": [{\"ok\": false, \"id\": \"b\"}]}",
                        new AuditPosition(4294967302L, 9))),
                Canonical.json(Map.of(
                        "at",
                        "2026-03-04T05:10:00.000001Z",
                        "headHash",
                        vectors.get(2).hash(),
                        "headSeq",
                        3L)),
                Canonical.of(signIn()),
                Canonical.json(unknown));

        assertThat(bodies).isEqualTo(vectors.stream().map(Vector::body).toList());
        String previous = ChainEntry.GENESIS;
        for (Vector vector : vectors) {
            previous = ChainEntry.hash(previous, vector.body());
            assertThat(previous).as("entry " + vector.seq()).isEqualTo(vector.hash());
        }
    }

    @Test
    void theContentDoesNotSayWhereInTheTrailTheRecordIs() {
        AuditRecord record = deletion("PENDING", null, null, null, new AuditPosition(1, 1));
        AuditRecord moved = deletion("PENDING", null, null, null, new AuditPosition(2, 5));

        assertThat(Canonical.of(record)).isNotEqualTo(Canonical.of(moved));
        assertThat(Canonical.contentOf(Canonical.of(record))).isEqualTo(Canonical.contentOf(moved));
    }

    @Test
    void anEntryIsAboutTheRecordItsBodyNames() {
        AuditRecord record = signIn();
        String body = Canonical.of(record);

        assertThat(Canonical.isAbout(body, 42L, record.position(), record.ts())).isTrue();
        assertThat(Canonical.isAbout(body, 43L, record.position(), record.ts())).isFalse();
        assertThat(Canonical.isAbout(body, 42L, new AuditPosition(1, 1), record.ts()))
                .isFalse();
        assertThat(Canonical.isAbout(body, 42L, record.position(), Instant.EPOCH))
                .isFalse();
        assertThat(Canonical.isAbout("{", 42L, record.position(), record.ts())).isFalse();
    }

    private static ChainEntry entry(AuditChainEntryKind kind, Long eventId, AuditPosition position, String body) {
        return new ChainEntry(4, kind, position, eventId, Instant.EPOCH, "a".repeat(64), "b".repeat(64), body);
    }

    @Test
    void onlyWhatHasTheShapeOfAGapOrAnAnchorIsOne() {
        String gap = vectors.getFirst().body();
        String anchor = "{\"at\":\"2026-03-04T05:10:00Z\",\"headHash\":\"" + "a".repeat(64) + "\",\"headSeq\":3}";
        String record = Canonical.of(signIn());
        AuditPosition position = new AuditPosition(1, 1);

        assertThat(Canonical.isGap(entry(AuditChainEntryKind.GAP, null, null, gap)))
                .isTrue();
        assertThat(Canonical.isGap(entry(
                        AuditChainEntryKind.GAP, null, null, vectors.getLast().body())))
                .isTrue();
        assertThat(Canonical.isAnchor(entry(AuditChainEntryKind.ANCHOR, null, null, anchor)))
                .isTrue();
        for (String body : List.of(
                record,
                anchor,
                "{\"count\":3,\"from\":\"2026-01-01T00:00:00Z\"}",
                "{\"count\":3,\"from\":\"2026-01-01T00:00:00Z\",\"to\":\"soon\"}",
                "{\"count\":0,\"from\":\"2026-01-01T00:00:00Z\",\"to\":\"2026-01-01T00:00:00Z\"}",
                "{\"count\":3,\"from\":\"2026-01-01T00:00:00Z\",\"to\":\"2026-01-01T00:00:00Z\",\"id\":7}",
                "[]",
                "{")) {
            assertThat(Canonical.isGap(entry(AuditChainEntryKind.GAP, null, null, body)))
                    .as(body)
                    .isFalse();
        }
        assertThat(Canonical.isGap(entry(AuditChainEntryKind.GAP, 7L, position, gap)))
                .isFalse();
        assertThat(Canonical.isAnchor(entry(AuditChainEntryKind.ANCHOR, 7L, position, anchor)))
                .isFalse();
        for (String body : List.of(record, gap, anchor.replace(":3}", ":2}"), anchor.replace("aaaa", "bbbb"))) {
            assertThat(Canonical.isAnchor(entry(AuditChainEntryKind.ANCHOR, null, null, body)))
                    .as(body)
                    .isFalse();
        }
    }

    private static String content(String outcome, String error, Long count, String detail) {
        return Canonical.contentOf(deletion(outcome, error, count, detail, new AuditPosition(1, 1)));
    }

    @Test
    void aRecordGetsItsOutcomeOnceAndOnlyARefusalGoesOnCounting() {
        String pending = content("PENDING", null, null, null);
        String failed = content("FAILURE", "no", 1L, "[1]");
        String refused = content("REFUSED", "no", 1L, null);

        assertThat(Canonical.canBecome(pending, failed)).isTrue();
        assertThat(Canonical.canBecome(failed, failed)).isTrue();
        assertThat(Canonical.canBecome(refused, content("REFUSED", "no", 9L, "[2]")))
                .isTrue();

        assertThat(Canonical.canBecome(failed, pending)).isFalse();
        assertThat(Canonical.canBecome(failed, content("SUCCESS", null, 1L, "[1]")))
                .isFalse();
        assertThat(Canonical.canBecome(failed, content("FAILURE", "no", 2L, "[1]")))
                .isFalse();
        assertThat(Canonical.canBecome(refused, content("REFUSED", "other", 1L, null)))
                .isFalse();
        assertThat(Canonical.canBecome(pending, failed.replace("alice", "mallory")))
                .isFalse();
        assertThat(Canonical.canBecome(
                        refused, content("REFUSED", "no", 9L, null).replace("alice", "mallory")))
                .isFalse();
    }

    @Test
    void hashesThatOlderReleasesWroteAreLeftOut() {
        for (String[] params :
                List.of(new String[] {"DELETE_QUEUE", "{\"paramsHash\":\"ab\",\"q\":1}", "{\"q\":1}"}, new String[] {
                    "PRODUCE_RECORD",
                    "{\"key\":{\"sha256\":\"ab\",\"bytes\":2},\"value\":null,\"headers\":[{\"name\":\"h\",\"sha256\":\"cd\"}]}",
                    "{\"headers\":[{\"name\":\"h\"}],\"key\":{\"bytes\":2},\"value\":null}"
                })) {
            String body = "{\"action\":\"" + params[0] + "\",\"params\":" + params[1] + ",\"position\":{}}";

            assertThat(Canonical.contentOf(body))
                    .as(Arrays.toString(params))
                    .isEqualTo("{\"action\":\"" + params[0] + "\",\"params\":" + params[2] + "}");
        }
    }
}
