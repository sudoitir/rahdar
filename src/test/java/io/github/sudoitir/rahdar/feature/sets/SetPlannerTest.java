package io.github.sudoitir.rahdar.feature.sets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.feature.sets.Planned.Change;
import io.github.sudoitir.rahdar.feature.sets.Planned.SetState;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.OperatorHandoff;
import io.github.sudoitir.rahdar.platform.broker.BrokerConnectionException;
import io.github.sudoitir.rahdar.platform.broker.BrokerSystems;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterEnvironmentIndex;
import io.github.sudoitir.rahdar.platform.clusters.RegisteredCluster;
import jakarta.validation.Validation;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** Reading a set and planning it, with kinds made for the test: a new kind needs nothing but its bean. */
class SetPlannerTest {

    private static final UUID EAST = UUID.randomUUID();
    private static final UUID WEST = UUID.randomUUID();
    private static final UUID HIDDEN = UUID.randomUUID();
    private static final UUID RABBIT = UUID.randomUUID();
    private static final UUID TWIN = UUID.randomUUID();
    private static final UUID LONE = UUID.randomUUID();
    private static final UUID ALONE = UUID.randomUUID();

    record Secret(String ref) {}

    record Thing(
            @NotBlank String name,
            @Min(1) Integer size,
            Map<String, String> settings,
            List<String> friends,
            Secret secret) {}

    /** A kind whose plan is given. */
    private static final class Things implements SetKind<Thing> {
        private final String section;
        private final String system;
        private final boolean onCluster;
        private int together = Integer.MAX_VALUE;
        private final List<UUID> asked = new ArrayList<>();
        private Function<SetPlace, Function<Declared<Thing>, Planned>> answer =
                _ -> _ -> Planned.create(List.of(new Change("size", null, "1")), List.of(), "thing.create");

        Things(String section, String system, boolean onCluster) {
            this.section = section;
            this.system = system;
            this.onCluster = onCluster;
        }

        @Override
        public String section() {
            return section;
        }

        @Override
        public String noun() {
            return "thing";
        }

        @Override
        public int order() {
            return section.length();
        }

        @Override
        public Class<Thing> entryType() {
            return Thing.class;
        }

        @Override
        public Optional<String> system() {
            return Optional.ofNullable(system);
        }

        @Override
        public boolean onCluster() {
            return onCluster;
        }

        @Override
        public int together() {
            return together;
        }

        @Override
        public Set<String> clearable() {
            return Set.of("size");
        }

        @Override
        public Set<String> secrets() {
            return Set.of("secret");
        }

        @Override
        public void check(Thing entry, Mistakes mistakes) {
            if (entry.settings() != null && entry.settings().containsKey("wrong")) {
                mistakes.add("settings.wrong", "Remove it.");
            }
        }

        @Override
        public String name(Thing entry) {
            return entry.name();
        }

        @Override
        public List<Planned> plan(SetPlace place, List<Declared<Thing>> entries) {
            synchronized (asked) {
                asked.add(place.clusterId());
            }
            return entries.stream().map(answer.apply(place)).toList();
        }
    }

    private final Things global = new Things("own", null, false);
    private final Things things = new Things("things", "kafka", true);
    private final Things quick = new Things("othe", "kafka", true);
    private final Things others = new Things("othersToo", "kafka", true);
    private final Things kept = new Things("keptByUsAll", null, true);
    private SetPlanner planner;

    @BeforeEach
    void engine() {
        engine(List.of(
                new Cluster(EAST, "east"),
                new Cluster(WEST, "west"),
                new Cluster(HIDDEN, "hidden"),
                new Cluster(RABBIT, "rabbit"),
                new Cluster(TWIN, "west"),
                new Cluster(LONE, "lone"),
                new Cluster(ALONE, "lone")));
    }

    private void engine(List<RegisteredCluster> all) {
        ClusterDirectory clusters = mock(ClusterDirectory.class);
        ClusterEnvironmentIndex environments = mock(ClusterEnvironmentIndex.class);
        ClusterAccessGuard access = mock(ClusterAccessGuard.class);
        BrokerSystems systems = mock(BrokerSystems.class);
        when(clusters.clusters()).thenAnswer(_ -> all);
        UUID prod = UUID.randomUUID();
        when(environments.environmentOf(WEST)).thenReturn(prod);
        when(environments.environmentNames(any())).thenReturn(Map.of(prod, "prod"));
        for (RegisteredCluster cluster : all) {
            when(access.mayVisible(cluster.getId())).thenReturn(!cluster.getId().equals(HIDDEN));
            when(systems.idOf(cluster.getId())).thenReturn(cluster.getId().equals(RABBIT) ? "rabbitmq" : "kafka");
        }
        when(systems.nameOf("kafka")).thenReturn("Kafka");
        when(systems.nameOf("rabbitmq")).thenReturn("RabbitMQ");
        OperatorHandoff handoff = mock(OperatorHandoff.class);
        when(handoff.callAs(any(), any()))
                .thenAnswer(call -> call.<Supplier<?>>getArgument(1).get());
        SetBinder binder =
                new SetBinder(Validation.buildDefaultValidatorFactory().getValidator());
        planner = new SetPlanner(
                new SetReader(
                        List.of(things, quick, others, kept, global), binder, clusters, environments, access, systems),
                handoff);
    }

    private record Cluster(UUID getId, String getName) implements RegisteredCluster {
        @Override
        public Instant getCreatedAt() {
            return Instant.EPOCH;
        }
    }

    private static final String VALUES = """
            format: 1
            clusters:
              main: { name: east }
              second: { name: west, environment: prod }
            """;

    private SetPlan plan(String document, String values) {
        return planner.plan(document, values, new SetPlanner.Limits(Duration.ofSeconds(5), Duration.ofSeconds(5)));
    }

    private List<SetProblem> problems(String document, String values) {
        SetInvalidException thrown = catchThrowableOfType(SetInvalidException.class, () -> plan(document, values));
        assertThat(thrown).as("mistakes").isNotNull();
        assertThat(thrown.total()).isEqualTo(thrown.problems().size());
        return thrown.problems();
    }

    @Test
    void entriesArePlannedOnTheirClusterAndKeepTheirLine() {
        SetPlan plan = plan("""
                format: 1
                set: orders
                clusters: [main, second]
                things:
                  - cluster: main
                    name: a
                  - cluster: second
                    name: a
                own:
                  - name: mine
                """, VALUES);

        assertThat(plan.items())
                .extracting(SetPlan.Item::section, SetPlan.Item::cluster, SetPlan.Item::name, SetPlan.Item::line)
                .containsExactly(
                        tuple("own", null, "mine", 10),
                        tuple("things", "main", "a", 5),
                        tuple("things", "second", "a", 7));
        assertThat(plan.ready()).isTrue();
        assertThat(things.asked).containsExactlyInAnyOrder(EAST, WEST);
        assertThat(plan.clusters())
                .extracting(SetPlan.Cluster::id, SetPlan.Cluster::environment)
                .containsExactly(tuple(EAST, null), tuple(WEST, "prod"));
    }

    @Test
    void everyMistakeIsToldAtOnceWithItsLineAndEntry() {
        List<SetProblem> problems = problems("""
                format: 2
                set: orders
                clusters: [main, second]
                things:
                  - cluster: main
                    name: a
                    size: many
                    colour: magenta
                  - cluster: other
                    size: 0
                  - cluster: main
                    name: b
                    settings: { wrong: x }
                  - cluster: main
                    name: c
                  - cluster: main
                    name: c
                nothings: []
                """, VALUES);

        assertThat(problems)
                .extracting(SetProblem::line, SetProblem::entry, SetProblem::field)
                .containsExactlyInAnyOrder(
                        tuple(1, null, "format"),
                        tuple(7, "thing a", "size"),
                        tuple(8, "thing a", "colour"),
                        tuple(9, "thing 2", "cluster"),
                        tuple(9, "thing 2", "name"),
                        tuple(10, "thing 2", "size"),
                        tuple(13, "thing b", "settings.wrong"),
                        tuple(16, "thing c", null),
                        tuple(18, null, "nothings"));
        assertThat(problems).allSatisfy(problem -> {
            assertThat(problem.document()).isEqualTo(SetProblem.SET);
            assertThat(problem.message()).doesNotContain("many").doesNotContain("magenta");
        });
        assertThat(things.asked).isEmpty();
    }

    @Test
    void aHiddenClusterGetsTheWordsOfOneThatDoesNotExist() {
        String document = """
                format: 1
                set: orders
                clusters: [main]
                """;
        String values = """
                format: 1
                clusters: { main: { name: %s } }
                """;

        String hidden =
                problems(document, values.formatted("hidden")).getFirst().message();
        String missing =
                problems(document, values.formatted("missing")).getFirst().message();

        assertThat(hidden).contains("or you may not see it");
        assertThat(hidden.replace("hidden", "missing")).isEqualTo(missing);
    }

    @Test
    void aNameSeveralClustersHaveNeedsItsEnvironment() {
        assertThat(problems("""
                format: 1
                set: orders
                clusters: [main]
                """, """
                format: 1
                clusters: { main: { name: west } }
                """)).singleElement().satisfies(problem -> {
            assertThat(problem.document()).isEqualTo(SetProblem.VALUES);
            assertThat(problem.message()).contains("Add its environment");
        });
    }

    @Test
    void aClusterWithoutAnEnvironmentIsNamedByWritingNull() {
        String document = "format: 1\nset: orders\nclusters: [main]\n";

        assertThat(plan(document, "format: 1\nclusters: { main: { name: west, environment: null } }\n")
                        .clusters())
                .extracting(SetPlan.Cluster::id)
                .containsExactly(TWIN);
        assertThat(problems(document, "format: 1\nclusters: { main: { name: lone, environment: null } }\n"))
                .singleElement()
                .satisfies(problem -> assertThat(problem.message()).contains("cannot tell them apart"));
        assertThat(problems(document, "format: 1\nclusters:\n  main:\n    name: west\n    environment:\n"))
                .singleElement()
                .satisfies(problem -> assertThat(problem.field()).isEqualTo("clusters.main.environment"));
    }

    @Test
    void aBlankIsAMistakeAndOnlyAWrittenNullTakesAway() {
        assertThat(problems("""
                format: 1
                set: orders
                own:
                  - name: a
                    size:
                  - name: b
                    settings:
                      x:
                  - name: ${blank}
                """, "format: 1\nvalues:\n  blank:\n"))
                .extracting(SetProblem::document, SetProblem::line)
                .contains(tuple(SetProblem.SET, 5), tuple(SetProblem.SET, 8), tuple(SetProblem.VALUES, 3));
    }

    @Test
    void numbersAreDecimal() {
        for (String number : List.of("010", "0x10", "10d", "+1", "1_000")) {
            assertThat(problems("format: 1\nset: orders\nown:\n  - { name: a, size: " + number + " }\n", null))
                    .as(number)
                    .singleElement()
                    .satisfies(problem -> assertThat(problem.field()).isEqualTo("size"));
        }
    }

    @Test
    void whatIsWrittenUnderASecretIsNotRepeated() {
        List<SetProblem> problems = problems("""
                format: 1
                set: orders
                own:
                  - { name: a, secret: { hunter2: x, hunter2: y } }
                """, null);

        assertThat(problems).hasSize(2).noneMatch(problem -> problem.toString().contains("hunter2"));
    }

    @Test
    void twoNamesForOneClusterAreRefused() {
        assertThat(problems("""
                format: 1
                set: orders
                clusters: [main, again]
                """, """
                format: 1
                clusters: { main: { name: east }, again: { name: east } }
                """))
                .singleElement()
                .satisfies(problem -> assertThat(problem.message()).contains("the same cluster"));
    }

    @Test
    void aKindIsRefusedOnAClusterOfAnotherSystem() {
        assertThat(problems("""
                format: 1
                set: orders
                clusters: [main]
                things:
                  - { cluster: main, name: a }
                """, """
                format: 1
                clusters: { main: { name: rabbit } }
                """))
                .singleElement()
                .satisfies(problem ->
                        assertThat(problem.message()).contains("RabbitMQ").contains("Kafka"));
    }

    @Test
    void aReferenceIsAWholeValueAndNothingElseIsRead() {
        List<Declared<Thing>> seen = new ArrayList<>();
        things.answer = _ -> declared -> {
            seen.add(declared);
            return Planned.unchanged(List.of());
        };
        plan("""
                format: 1
                set: orders
                clusters: [main]
                things:
                  - cluster: main
                    name: a
                    size: ${size}
                    friends: ${friends}
                  - cluster: main
                    name: b
                    size: null
                    settings: { x: null }
                """, VALUES.replace("  second: { name: west, environment: prod }\n", "") + """
                values:
                  size: 7
                  friends: ["x: y", z]
                """);

        assertThat(seen.getFirst().entry()).isEqualTo(new Thing("a", 7, null, List.of("x: y", "z"), null));
        assertThat(seen.getLast().cleared()).containsExactly("size");
        assertThat(seen.getLast().entry().settings()).containsEntry("x", null);

        assertThat(problems("""
                format: 1
                set: orders
                own:
                  - name: ${file:/etc/passwd}
                  - name: pre-${size}
                  - name: ${none}
                """, """
                format: 1
                values: { size: 7 }
                """))
                .extracting(SetProblem::document, SetProblem::line)
                .contains(
                        tuple(SetProblem.SET, 4),
                        tuple(SetProblem.SET, 5),
                        tuple(SetProblem.SET, 6),
                        tuple(SetProblem.VALUES, 2));
    }

    @Test
    void aListReferredToAgainAndAgainIsCut() {
        String document = "format: 1\nset: orders\nown:\n" + "  - { name: a, friends: \"${many}\" }\n".repeat(2_000);
        String values = "format: 1\nvalues:\n  many: [" + "x, ".repeat(999) + "x]\n";

        assertThat(problems(document, values))
                .anySatisfy(problem -> assertThat(problem.message()).contains("more than 200000 values"));
    }

    @Test
    void aSetWithTooManyEntriesIsRefused() {
        String document = "format: 1\nset: orders\nown:\n" + "  - { name: a }\n".repeat(SetReader.MAX_ENTRIES + 1);

        assertThat(problems(document, null))
                .anySatisfy(problem -> assertThat(problem.message()).contains("more than 5000 entries"));
    }

    @Test
    void aClusterThatDoesNotAnswerIsUnknownAndAskedOnce() {
        things.answer = place -> {
            if (place.clusterId().equals(EAST)) {
                throw new BrokerConnectionException(BrokerConnectionException.Kind.UNREACHABLE, "It is away.");
            }
            return _ -> Planned.unchanged(List.of());
        };
        SetPlan plan = plan("""
                format: 1
                set: orders
                clusters: [main, second]
                things:
                  - { cluster: main, name: a }
                  - { cluster: second, name: a }
                othersToo:
                  - { cluster: main, name: a }
                keptByUsAll:
                  - { cluster: main, name: a }
                """, VALUES);

        assertThat(plan.items())
                .extracting(
                        SetPlan.Item::section,
                        SetPlan.Item::cluster,
                        i -> i.planned().state(),
                        i -> i.planned().reason())
                .containsExactlyInAnyOrder(
                        tuple("things", "main", SetState.UNKNOWN, "It is away."),
                        tuple("things", "second", SetState.UNCHANGED, null),
                        tuple("othersToo", "main", SetState.UNKNOWN, "It is away."),
                        tuple("keptByUsAll", "main", SetState.CREATE, null));
        assertThat(plan.ready()).isFalse();
        assertThat(others.asked).isEmpty();
    }

    @Test
    void aClusterThatHangsIsUnknownWhenTheTimeIsOver() {
        things.answer = _ -> {
            try {
                Thread.sleep(Duration.ofSeconds(20));
            } catch (InterruptedException _) {
                Thread.currentThread().interrupt();
            }
            return _ -> Planned.unchanged(List.of());
        };

        SetPlan plan = planner.plan(
                """
                format: 1
                set: orders
                clusters: [main]
                things:
                  - { cluster: main, name: a }
                """,
                "format: 1\nclusters: { main: { name: east } }\n",
                new SetPlanner.Limits(Duration.ofSeconds(5), Duration.ofMillis(200)));

        assertThat(plan.items())
                .singleElement()
                .satisfies(item -> assertThat(item.planned().state()).isEqualTo(SetState.UNKNOWN));
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void whatAClusterSaysInAnErrorNobodyKnowsIsNotPassedOnAndItIsStillAsked(CapturedOutput output) {
        things.answer = _ -> {
            throw new BrokerConnectionException(
                    BrokerConnectionException.Kind.BAD_RESPONSE,
                    "Odd: hidden-example",
                    new IllegalStateException("hidden-example"));
        };

        SetPlan plan = plan("""
                format: 1
                set: orders
                clusters: [main]
                things:
                  - { cluster: main, name: a }
                othersToo:
                  - { cluster: main, name: a }
                """, "format: 1\nclusters: { main: { name: east } }\n");

        assertThat(plan.items())
                .extracting(SetPlan.Item::section, item -> item.planned().state())
                .containsExactlyInAnyOrder(tuple("things", SetState.UNKNOWN), tuple("othersToo", SetState.CREATE));
        assertThat(plan.toString() + output).doesNotContain("hidden-example");
        assertThat(output).contains("BrokerConnectionException, caused by IllegalStateException");
    }

    @Test
    void theBatchesThatWerePlannedBeforeAClusterWentSilentAreKept() {
        things.together = 2;
        things.answer = _ -> {
            if (things.asked.size() == 2) {
                throw new BrokerConnectionException(BrokerConnectionException.Kind.UNREACHABLE, "It is away.");
            }
            return _ -> Planned.unchanged(List.of());
        };

        SetPlan plan = plan("""
                format: 1
                set: orders
                clusters: [main]
                things:
                  - { cluster: main, name: a }
                  - { cluster: main, name: b }
                  - { cluster: main, name: c }
                  - { cluster: main, name: d }
                  - { cluster: main, name: e }
                """, "format: 1\nclusters: { main: { name: east } }\n");

        assertThat(plan.items())
                .extracting(SetPlan.Item::name, item -> item.planned().state())
                .containsExactly(
                        tuple("a", SetState.UNCHANGED),
                        tuple("b", SetState.UNCHANGED),
                        tuple("c", SetState.UNKNOWN),
                        tuple("d", SetState.UNKNOWN),
                        tuple("e", SetState.UNKNOWN));
        assertThat(things.asked).hasSize(2);
    }

    @Test
    void moreHangingClustersThanTurnsLeaveTheRestNotAskedAndWhatIsKeptHerePlanned() {
        List<RegisteredCluster> many = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            many.add(new Cluster(UUID.randomUUID(), "c" + i));
        }
        engine(many);
        things.answer = _ -> {
            try {
                Thread.sleep(Duration.ofSeconds(20));
            } catch (InterruptedException _) {
                Thread.currentThread().interrupt();
            }
            return _ -> Planned.unchanged(List.of());
        };
        StringBuilder document = new StringBuilder("format: 1\nset: orders\nclusters: [");
        StringBuilder values = new StringBuilder("format: 1\nclusters:\n");
        StringBuilder entries = new StringBuilder("own:\n  - { name: a }\nthings:\n");
        StringBuilder quick = new StringBuilder("keptByUsAll:\n");
        StringBuilder first = new StringBuilder("othe:\n");
        for (int i = 0; i < 20; i++) {
            document.append(i == 0 ? "" : ", ").append("c").append(i);
            values.append("  c" + i + ": { name: c" + i + " }\n");
            entries.append("  - { cluster: c" + i + ", name: a }\n");
            quick.append("  - { cluster: c" + i + ", name: a }\n");
            first.append("  - { cluster: c" + i + ", name: a }\n");
        }
        document.append("]\n").append(entries).append(quick).append(first);

        SetPlan plan = planner.plan(
                document.toString(),
                values.toString(),
                new SetPlanner.Limits(Duration.ofSeconds(6), Duration.ofSeconds(4)));

        assertThat(plan.items())
                .filteredOn(
                        item -> item.section().equals("own") || item.section().equals("keptByUsAll"))
                .hasSize(21)
                .allMatch(item -> item.planned().state() == SetState.CREATE);
        Map<Boolean, List<SetPlan.Item>> asked = plan.items().stream()
                .filter(item -> item.section().equals("things"))
                .collect(Collectors.partitioningBy(
                        item -> item.planned().reason().contains("did not answer in time")));
        assertThat(asked.get(true)).hasSize(16);
        assertThat(asked.get(false))
                .hasSize(4)
                .allMatch(item -> item.planned().reason().contains("was not asked"));
        // What a cluster answered before it hung is kept.
        assertThat(plan.items())
                .filteredOn(item -> item.section().equals("othe"))
                .filteredOn(item -> item.planned().state() == SetState.CREATE)
                .hasSize(16);
    }

    @Test
    void aMissingPermissionIsToldBesideThePlanAndNotInItsEtag() {
        String document = "format: 1\nset: orders\nown:\n  - { name: a }\n";
        SetPlan may = plan(document, null);
        assertThat(may.allowed()).isTrue();

        global.answer = _ -> _ -> Planned.create(List.of(new Change("size", null, "1")), List.of(), "thing.create")
                .lacking("You need thing:write.");
        SetPlan mayNot = plan(document, null);
        assertThat(mayNot.ready()).isTrue();
        assertThat(mayNot.allowed()).isFalse();
        assertThat(mayNot.etag()).isEqualTo(may.etag());

        assertThat(plan(document + "# a comment\n", null).etag()).isNotEqualTo(may.etag());
        assertThat(plan(document, "format: 1\n").etag()).isNotEqualTo(may.etag());

        global.answer = _ -> _ -> Planned.create(List.of(new Change("size", null, "1")), List.of(), "thing.create")
                .unchecked("Its address was not checked.");
        assertThat(plan(document, null).ready()).isFalse();
        assertThat(plan(document, null).etag()).isEqualTo(may.etag());

        global.answer = _ -> _ -> Planned.unknown("It is away.");
        assertThat(plan(document, null).items().getFirst().planned().allowed()).isNull();
        assertThat(plan(document, null).allowed()).isFalse();
    }

    @Test
    void aKindThatFailsDoesNotSayWhyInItsOwnWords() {
        global.answer = _ -> {
            throw new IllegalStateException("password=example");
        };

        SetPlan plan = plan("format: 1\nset: orders\nown:\n  - { name: a }\n", null);

        assertThat(plan.items().getFirst().planned().state()).isEqualTo(SetState.UNKNOWN);
        assertThat(plan.items().getFirst().planned().reason()).doesNotContain("example");
    }

    @Test
    void theEtagFollowsWhatWouldChangeAndWhatIsNotShown() {
        String document = "format: 1\nset: orders\nown:\n  - { name: a }\n";
        String first = plan(document, null).etag();
        assertThat(plan(document, null).etag()).isEqualTo(first);

        global.answer = _ -> _ -> Planned.create(List.of(new Change("size", null, "1")), List.of(), "thing.create")
                .observing("another path");

        assertThat(plan(document, null).etag()).isNotEqualTo(first);
    }

    @Test
    void aKindSeesWhatTheSetDeclaresOnNoCluster() {
        kept.answer = place -> _ -> Planned.blocked(
                List.of(),
                place.declares().test("own", "a") + " " + place.declares().test("own", "b"));

        SetPlan plan = plan("""
                format: 1
                set: orders
                clusters: [main]
                own:
                  - { name: a }
                keptByUsAll:
                  - { cluster: main, name: x }
                """, "format: 1\nclusters: { main: { name: east } }\n");

        assertThat(plan.items().getLast().planned().reason()).isEqualTo("true false");
    }
}
