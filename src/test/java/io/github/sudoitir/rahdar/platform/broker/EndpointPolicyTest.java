package io.github.sudoitir.rahdar.platform.broker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.sudoitir.rahdar.platform.broker.EndpointPolicy.Resolver;
import io.github.sudoitir.rahdar.platform.broker.EndpointPolicy.Rules;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class EndpointPolicyTest {

    private static final Resolver LITERAL = host -> List.of(InetAddress.getByName(host));

    private static EndpointPolicy policy(Rules rules, Resolver resolver) {
        return new EndpointPolicy(() -> rules, resolver);
    }

    private static final Rules DEFAULT = new Rules(List.of(), List.of(), List.of());

    @ParameterizedTest
    @CsvSource({
        "http://169.254.169.254/latest/meta-data, link-local",
        "169.254.169.254:9092, link-local",
        "tcp://[fe80::1]:61616, link-local",
        "tcp://[::ffff:169.254.1.1]:61616, link-local",
        "ssl://0.0.0.0:61617, unspecified",
        "[::]:9092, unspecified",
    })
    void refusedByDefault(String endpoint, String rule) {
        assertThat(policy(DEFAULT, LITERAL).inspect(endpoint))
                .hasValueSatisfying(refusal -> assertThat(refusal.rule()).isEqualTo(rule));
    }

    @ParameterizedTest
    @CsvSource({
        "tcp://10.0.4.7:61616",
        "10.0.0.1:9092",
        "http://127.0.0.1:8161/console/jolokia",
        "https://[2001:db8::1]:8161",
        "kafka-1.example.org:9092",
    })
    void allowedByDefault(String endpoint) {
        assertThat(policy(DEFAULT, host -> {
                            if (host.contains("example")) {
                                return List.of(InetAddress.getByName("93.184.216.34"));
                            }
                            return LITERAL.resolve(host);
                        })
                        .inspect(endpoint))
                .isEmpty();
    }

    @Test
    void everyHostOfAFailoverUriIsChecked() {
        assertThat(policy(DEFAULT, LITERAL).inspect("failover:(tcp://10.0.0.1:61616,tcp://169.254.169.254:61616)"))
                .hasValueSatisfying(refusal -> assertThat(refusal.host()).isEqualTo("169.254.169.254"));
    }

    @Test
    void anAllowedRangeOverridesTheDefaultButNotADenial() {
        Rules allow = new Rules(List.of(), List.of("169.254.10.0/24"), List.of());
        assertThat(policy(allow, LITERAL).inspect("tcp://169.254.10.5:61616")).isEmpty();
        assertThat(policy(allow, LITERAL).inspect("tcp://169.254.11.5:61616")).isPresent();

        Rules both = new Rules(List.of("169.254.10.0/25"), List.of("169.254.10.0/24"), List.of());
        assertThat(policy(both, LITERAL).inspect("tcp://169.254.10.5:61616"))
                .hasValueSatisfying(refusal -> assertThat(refusal.rule()).isEqualTo("denied-range"));
    }

    @Test
    void aDeniedRangeRefusesAPrivateAddress() {
        Rules deny = new Rules(List.of("10.9.0.0/16", "fd00::/8"), List.of(), List.of());
        assertThat(policy(deny, LITERAL).inspect("10.9.4.1:9092"))
                .hasValueSatisfying(refusal -> assertThat(refusal.rule()).isEqualTo("denied-range"));
        assertThat(policy(deny, LITERAL).inspect("[fd00::5]:9092")).isPresent();
        assertThat(policy(deny, LITERAL).inspect("10.8.4.1:9092")).isEmpty();
    }

    @Test
    void aDeniedHostPatternIsMatchedBeforeResolutionAndIgnoresCase() {
        Rules deny = new Rules(List.of(), List.of(), List.of("*.internal", "db?.example.org"));
        Resolver unreachable = host -> {
            throw new UnknownHostException(host);
        };
        assertThat(policy(deny, unreachable).inspect("tcp://DB.Internal:61616"))
                .hasValueSatisfying(refusal -> assertThat(refusal.rule()).isEqualTo("denied-host"));
        assertThat(policy(deny, unreachable).inspect("db1.example.org:9092")).isPresent();
        // Not denied by a pattern, so they go on to be resolved, and this resolver knows no name.
        assertThat(policy(deny, unreachable).inspect("db10.example.org:9092"))
                .hasValueSatisfying(refusal -> assertThat(refusal.rule()).isEqualTo("unresolvable"));
        assertThat(policy(deny, unreachable).inspect("internal:9092"))
                .hasValueSatisfying(refusal -> assertThat(refusal.rule()).isEqualTo("unresolvable"));
    }

    @Test
    void aNameThatResolvesToALinkLocalAddressIsRefusedOnEveryCheck() {
        AtomicInteger calls = new AtomicInteger();
        Resolver rebinding =
                host -> List.of(InetAddress.getByName(calls.getAndIncrement() == 0 ? "10.0.0.5" : "169.254.169.254"));
        EndpointPolicy policy = policy(DEFAULT, rebinding);

        assertThat(policy.inspect("tcp://broker.example.org:61616")).isEmpty();
        assertThat(policy.inspect("tcp://broker.example.org:61616")).hasValueSatisfying(refusal -> {
            assertThat(refusal.rule()).isEqualTo("link-local");
            assertThat(refusal.address()).isEqualTo("169.254.169.254");
        });
        assertThat(calls).hasValue(2);
    }

    @Test
    void aNameThatDoesNotResolveIsRefused() {
        Resolver none = host -> {
            throw new UnknownHostException(host);
        };
        assertThat(policy(DEFAULT, none).inspect("tcp://nowhere.invalid:61616")).hasValueSatisfying(refusal -> {
            assertThat(refusal.rule()).isEqualTo("unresolvable");
            assertThat(refusal.host()).isEqualTo("nowhere.invalid");
        });
    }

    @ParameterizedTest
    @CsvSource({
        "http://169.254.169.254#x/api/jolokia, link-local",
        "http://user@169.254.169.254:8161/, link-local",
        "http://a@b@169.254.169.254/, unparseable",
        "http:///path, unparseable",
        "tcp://:61616, unparseable",
        "'http://169.254.169.254:8161/api/jolokia/(10.0.0.1)', link-local",
        "'http://169.254.169.254/?x=(10.0.0.1)', link-local",
        "'tcp://169.254.169.254:61616?jms.clientID=(10.0.0.1)', link-local",
        "'failover:(tcp://10.0.0.1:61616,tcp://169.254.169.254:61616)?randomize=false', link-local",
        "http://[fe80::1/, unparseable",
    })
    void theHostIsReadAsAUriReadsItAndAnUnreadableOneIsRefused(String endpoint, String rule) {
        assertThat(policy(DEFAULT, LITERAL).inspect(endpoint))
                .hasValueSatisfying(refusal -> assertThat(refusal.rule()).isEqualTo(rule));
    }

    @Test
    void anUnresolvableHostIsRefusedWhenTypedAndLetThroughAtConnect() {
        EndpointPolicy policy = policy(DEFAULT, host -> {
            throw new UnknownHostException(host);
        });
        assertThat(policy.inspect("tcp://artemis-primary:61616"))
                .hasValueSatisfying(refusal -> assertThat(refusal.rule()).isEqualTo("unresolvable"));
        assertThat(policy.inspect("tcp://artemis-primary:61616", false)).isEmpty();
        assertThatCode(() -> policy.requireAtConnect("node", "tcp://artemis-primary:61616"))
                .doesNotThrowAnyException();
    }

    @Test
    void onlyAWholeCompositeIsTakenApart() {
        assertThat(EndpointPolicy.compositeMembers("failover:(tcp://a:1,tcp://b:2)?randomize=false"))
                .contains("tcp://a:1,tcp://b:2");
        assertThat(EndpointPolicy.compositeMembers("(tcp://a:1)")).contains("tcp://a:1");
        assertThat(EndpointPolicy.compositeMembers("http://h/api/(x)")).isEmpty();
        assertThat(EndpointPolicy.compositeMembers("tcp://h:1?x=(y)")).isEmpty();
        assertThat(EndpointPolicy.compositeMembers("failover:(tcp://a:1)tail")).isEmpty();
        assertThat(EndpointPolicy.compositeMembers("tcp://h:1")).isEmpty();
    }

    @Test
    void aHostNameWithAnUnderscoreIsStillRead() {
        assertThat(policy(DEFAULT, host -> List.of(InetAddress.getByName("10.0.0.9")))
                        .inspect("tcp://my_broker:61616"))
                .isEmpty();
    }

    @Test
    void requireNamesTheFieldAndTheRule() {
        assertThatThrownBy(() -> policy(DEFAULT, LITERAL).require("nodes[0].jolokiaUrl", "http://169.254.169.254/"))
                .isInstanceOfSatisfying(EndpointRefusedException.class, e -> {
                    assertThat(e.field()).isEqualTo("nodes[0].jolokiaUrl");
                    assertThat(e.rule()).isEqualTo("link-local");
                    assertThat(e.getMessage()).contains("169.254.169.254");
                });
    }

    @Test
    void theSettingsListsAreValidated() {
        EndpointPolicy.requireRanges("10.0.0.0/8, 192.168.1.5, fd00::/8");
        EndpointPolicy.requireRanges("");
        assertThatThrownBy(() -> EndpointPolicy.requireRanges("10.0.0.0/40"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> EndpointPolicy.requireRanges("not a range"))
                .isInstanceOf(IllegalArgumentException.class);
        EndpointPolicy.requireHostPatterns("*.internal,db?.example.org");
        assertThatThrownBy(() -> EndpointPolicy.requireHostPatterns("a b"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aBlankOrMissingEndpointIsNothingToCheck() {
        assertThat(policy(DEFAULT, LITERAL).inspect(null)).isEmpty();
        assertThat(policy(DEFAULT, LITERAL).inspect("   ")).isEmpty();
    }

    @Test
    void requireLetsAnAllowedEndpointThroughAndAtConnectRefusesAnAddressItCanPlace() {
        assertThatCode(() -> policy(DEFAULT, LITERAL).require("jolokiaUrl", "http://10.0.0.1:8161/"))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> policy(DEFAULT, LITERAL).requireAtConnect("advertised", "tcp://169.254.169.254:1"))
                .isInstanceOfSatisfying(EndpointRefusedException.class, e -> {
                    assertThat(e.field()).isEqualTo("advertised");
                    assertThat(e.rule()).isEqualTo("link-local");
                });
    }

    @Test
    void aBareCompositeAndItsSpacedMembersAreEachChecked() {
        assertThat(EndpointPolicy.hostsOf("(tcp://a:1, tcp://b:2)")).containsExactly("a", "b");
        assertThat(EndpointPolicy.hostsOf("failover:(tcp://a:1,b:2)?randomize=false"))
                .containsExactly("a", "b");
        assertThat(EndpointPolicy.hostsOf(" my_broker:61616 ")).containsExactly("my_broker");
        assertThat(EndpointPolicy.hostsOf("tcp://[2001:db8::1]:61616")).containsExactly("2001:db8::1");
    }

    @Test
    void aCompositeWithAMemberThatHasNoHostIsUnparseable() {
        assertThat(policy(DEFAULT, LITERAL).inspect("failover:(tcp://10.0.0.1:1,tcp://:2)"))
                .hasValueSatisfying(refusal -> {
                    assertThat(refusal.rule()).isEqualTo("unparseable");
                    assertThat(refusal.host()).isNull();
                    assertThat(refusal.reason()).contains("cannot read");
                });
    }

    @Test
    void anIpv4MappedAddressIsJudgedAsItsIpv4FormAndAnotherMappedFormIsNot() {
        Rules deny = new Rules(List.of("10.9.0.0/16"), List.of(), List.of());
        assertThat(policy(deny, LITERAL).inspect("[::ffff:10.9.1.1]:9092"))
                .hasValueSatisfying(refusal -> assertThat(refusal.rule()).isEqualTo("denied-range"));
        // ::1 is not mapped, and is neither link-local nor unspecified.
        assertThat(policy(DEFAULT, LITERAL).inspect("[::1]:9092")).isEmpty();
    }

    @Test
    void aDeniedRangeMayBeWrittenInMappedIpv6FormAndABareAddressIsAHostRange() {
        Rules mapped = new Rules(List.of("::ffff:10.9.0.0/112"), List.of(), List.of());
        assertThat(policy(mapped, LITERAL).inspect("10.9.4.1:9092")).isPresent();
        assertThat(policy(mapped, LITERAL).inspect("10.10.4.1:9092")).isEmpty();

        Rules single = new Rules(List.of("10.0.0.5"), List.of(), List.of());
        assertThat(policy(single, LITERAL).inspect("10.0.0.5:9092")).isPresent();
        assertThat(policy(single, LITERAL).inspect("10.0.0.6:9092")).isEmpty();
    }

    @Test
    void aMalformedRangeInTheSettingsIsRejectedWhenItIsUsed() {
        Rules broken = new Rules(List.of("10.0.0.0/abc"), List.of(), List.of());
        assertThatThrownBy(() -> policy(broken, LITERAL).inspect("10.0.0.1:9092"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("not an address range");
        assertThatThrownBy(() -> EndpointPolicy.requireRanges("10.0.0.0/-1"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("out of range");
        assertThatThrownBy(() -> EndpointPolicy.requireRanges("::ffff:10.0.0.0/64"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("out of range");
        assertThatThrownBy(() -> EndpointPolicy.requireRanges("no such host!/8"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("not an address range");
    }

    @Test
    void anUnspecifiedAddressIsAllowedByARangeThatCoversItAndAnIpv6LinkLocalByItsOwn() {
        Rules allow = new Rules(List.of(), List.of("0.0.0.0/32", "fe80::/10"), List.of());
        assertThat(policy(allow, LITERAL).inspect("ssl://0.0.0.0:61617")).isEmpty();
        assertThat(policy(allow, LITERAL).inspect("tcp://[fe80::1]:61616")).isEmpty();
        assertThat(policy(allow, LITERAL).inspect("[::]:9092")).isPresent();
    }

    @Test
    void aNameResolvingToSeveralAddressesIsRefusedForTheFirstOneThatIsRefused() {
        Resolver both = host -> List.of(InetAddress.getByName("10.0.0.5"), InetAddress.getByName("0.0.0.0"));

        assertThat(policy(DEFAULT, both).inspect("tcp://multi.example.org:61616"))
                .hasValueSatisfying(refusal -> {
                    assertThat(refusal.rule()).isEqualTo("unspecified");
                    assertThat(refusal.address()).isEqualTo("0.0.0.0");
                    assertThat(refusal.reason()).contains("unspecified");
                });
    }
}
