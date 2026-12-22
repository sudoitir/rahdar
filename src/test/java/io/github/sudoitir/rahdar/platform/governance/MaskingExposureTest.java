package io.github.sudoitir.rahdar.platform.governance;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** Which changes to the masking rules can show a value that is masked today. */
class MaskingExposureTest {

    private static final RuleFacts CUSTOMER = rule(null, "customerName", "PERSONAL", null, true);
    private static final RuleFacts TOKEN = rule(null, "*token*", "CREDENTIAL", null, true);

    private static RuleFacts rule(String pattern, String selector, String dataClass, String action, boolean enabled) {
        return new RuleFacts(pattern, "PROPERTY", selector, dataClass, action, enabled, false);
    }

    private static RuleFacts exception(boolean enabled) {
        return new RuleFacts("orders", "PROPERTY", "ref", "PHONE", "CLEAR", enabled, true);
    }

    private static MaskingExposure of(RuleFacts before, RuleFacts after, RuleFacts... others) {
        Map<UUID, RuleFacts> byId = new LinkedHashMap<>();
        for (int i = 0; i < others.length; i++) {
            byId.put(new UUID(0, i), others[i]);
        }
        return MaskingExposure.of(before, after, byId);
    }

    private static boolean exposes(RuleFacts before, RuleFacts after, RuleFacts... others) {
        return of(before, after, others).any();
    }

    @Test
    void removingTurningOffAndWeakeningARuleExpose() {
        assertThat(of(CUSTOMER, null).own()).isTrue();
        assertThat(of(CUSTOMER, CUSTOMER.withEnabled(false)).own()).isTrue();
        assertThat(of(CUSTOMER, rule(null, "customerName", "PERSONAL", "PARTIAL", true))
                        .own())
                .isTrue();
        assertThat(of(TOKEN, rule(null, "*token*", "PERSONAL", "DROP", true)).own())
                .as("a credential is hidden from everyone, any other class is not")
                .isTrue();
    }

    @Test
    void aRuleThatNamesFewerValuesExposesTheRest() {
        assertThat(of(CUSTOMER, rule("orders.#", "customerName", "PERSONAL", null, true))
                        .own())
                .isTrue();
        assertThat(of(CUSTOMER, rule(null, "name", "PERSONAL", null, true)).own())
                .isTrue();
        assertThat(of(rule("orders.#", "customerName", "CREDENTIAL", null, true), TOKEN)
                        .own())
                .isTrue();
        assertThat(exposes(rule("orders.#", "sessionToken", "CREDENTIAL", null, true), TOKEN))
                .isFalse();
    }

    @Test
    void strengtheningAndCredentialRulesDoNot() {
        assertThat(exposes(null, TOKEN)).isFalse();
        assertThat(exposes(TOKEN.withEnabled(false), TOKEN)).isFalse();
        assertThat(exposes(CUSTOMER, rule(null, "customerName", "CREDENTIAL", null, true)))
                .isFalse();
        assertThat(exposes(CUSTOMER.withEnabled(false), null)).isFalse();
        assertThat(exposes(CUSTOMER, CUSTOMER, TOKEN)).isFalse();
    }

    @Test
    void aRuleThatEndsAutomaticDetectionSaysSo() {
        MaskingExposure note = of(null, rule(null, "note", "PERSONAL", null, true));

        assertThat(note.detection())
                .as("a token in it was dropped, and is now sealed and shown in clear")
                .isTrue();
        assertThat(note.own()).isFalse();
        assertThat(of(null, rule(null, "note", "CREDENTIAL", "PARTIAL", true)).detection())
                .isTrue();
        assertThat(of(null, rule(null, "sessionToken", "PERSONAL", null, true), TOKEN)
                        .detection())
                .as("a rule decided for it already")
                .isFalse();
    }

    @Test
    void wildcardsThatPartlyOverlapAStricterRuleExpose() {
        RuleFacts auth = rule("orders.#", "x-auth*", "PERSONAL", "PARTIAL", true);

        assertThat(of(null, auth, TOKEN).rules()).as("x-auth-token").isEqualTo(1);
        assertThat(of(null, auth, TOKEN.withEnabled(false)).rules()).isZero();
        assertThat(of(null, auth, rule("payments.*", "*token*", "CREDENTIAL", null, true))
                        .rules())
                .isZero();
        assertThat(of(null, rule("*.eu", "card", "PAN", "PARTIAL", true), rule("orders.#", "card", "PAN", "DROP", true))
                        .rules())
                .as("within a tier the strictest decides")
                .isZero();
    }

    @Test
    void aRuleThatLosesItsFieldsToAWeakerOneExposes() {
        RuleFacts dropped = rule("orders.eu", "card", "PAN", "DROP", true);
        RuleFacts partial = rule("orders.#", "card", "PAN", "PARTIAL", true);

        assertThat(of(dropped, rule(null, "card", "PAN", "DROP", true), partial).rules())
                .isEqualTo(1);
        assertThat(exposes(dropped, rule("orders.*", "card", "PAN", "REDACT", true), partial))
                .as("it only takes more fields, from detection and from a weaker rule")
                .isFalse();
    }

    @Test
    void aRuleAnotherStillCoversExposesNothingWhenItGoes() {
        assertThat(exposes(rule(null, "sessionToken", "CREDENTIAL", null, true), null, TOKEN))
                .isFalse();
        assertThat(exposes(CUSTOMER, null, TOKEN)).isTrue();
    }

    @Test
    void anExceptionExposesWhenItStartsAndNotWhenItEnds() {
        assertThat(exposes(null, exception(true))).isTrue();
        assertThat(exposes(exception(false), exception(true))).isTrue();
        assertThat(exposes(exception(true), exception(false))).isFalse();
        assertThat(exposes(exception(true), null)).isFalse();
        assertThat(exposes(exception(true), exception(true))).isFalse();
    }

    @Test
    void thePinFollowsTheRulesThatShareAField() {
        RuleFacts auth = rule("orders.#", "x-auth*", "PERSONAL", "PARTIAL", true);

        assertThat(of(null, auth, TOKEN).pin())
                .isNotEqualTo(of(null, auth, TOKEN, rule(null, "x-*", "CREDENTIAL", null, true))
                        .pin());
        assertThat(of(null, auth, TOKEN).pin())
                .isEqualTo(of(null, auth, TOKEN, CUSTOMER).pin());
    }

    // ---- generated policies --------------------------------------------------------------------------

    /** Rules over few letters, so that they meet often. */
    private static final class Rules {
        private final Random random;

        Rules(long seed) {
            random = new Random(seed);
        }

        private String letters(String from, int length) {
            StringBuilder out = new StringBuilder();
            for (int i = random.nextInt(length) + 1; i > 0; i--) {
                out.append(from.charAt(random.nextInt(from.length())));
            }
            return out.toString();
        }

        private <T> T one(List<T> of) {
            return of.get(random.nextInt(of.size()));
        }

        RuleFacts next(boolean exception) {
            String pattern = random.nextInt(5) < 2
                    ? null
                    : String.join(".", Arrays.asList(letters("ab*#", 3).split("")));
            return new RuleFacts(
                    pattern,
                    random.nextInt(8) == 0 ? "HEADER" : "PROPERTY",
                    letters("ab*", 3),
                    exception ? one(List.of("CREDENTIAL", "EMAIL")) : one(List.of("CREDENTIAL", "EMAIL", "PERSONAL")),
                    exception ? "CLEAR" : one(Arrays.asList(null, "DROP", "PARTIAL", "REDACT")),
                    random.nextInt(8) > 0,
                    exception);
        }

        /** A change: the rule before and after, one of which can be null. */
        RuleFacts[] change() {
            boolean exception = random.nextInt(6) == 0;
            RuleFacts before = random.nextInt(4) == 0 ? null : next(exception);
            RuleFacts after = before != null && random.nextInt(4) == 0 ? null : next(exception);
            if (before != null && after != null && random.nextBoolean()) {
                after = new RuleFacts(
                        random.nextBoolean() ? before.destinationPattern() : after.destinationPattern(),
                        before.target(),
                        random.nextBoolean() ? before.selector() : after.selector(),
                        after.dataClass(),
                        after.action(),
                        after.enabled(),
                        exception);
            }
            return new RuleFacts[] {before, after};
        }

        Map<UUID, RuleFacts> others(int count) {
            Map<UUID, RuleFacts> others = new HashMap<>();
            for (int i = 0; i < count; i++) {
                others.put(new UUID(0, i), next(random.nextInt(6) == 0));
            }
            return others;
        }
    }

    private static List<RuleFacts> with(RuleFacts rule, Map<UUID, RuleFacts> others) {
        List<RuleFacts> all = new ArrayList<>(others.values());
        if (rule != null) {
            all.add(rule);
        }
        return all;
    }

    private static final String SECRET = "Bearer abcdefgh12345678";
    private static final List<String> VALUES =
            List.of(SECRET + " jane@example.com WXYZ9876", "WXYZ jane@example.com " + SECRET);
    private static final List<String> PIECES = List.of("abcdefgh", "5678", "jane@", "WXYZ", "9876");

    private static PolicyEngine engine(List<RuleFacts> rules) {
        List<Rule> all = new ArrayList<>();
        for (RuleFacts r : rules) {
            all.add(new Rule(
                    new UUID(1, all.size()),
                    r.destinationPattern(),
                    RuleTarget.valueOf(r.target()),
                    r.selector(),
                    DataClass.valueOf(r.dataClass()),
                    r.action() == null ? null : Action.valueOf(r.action()),
                    false,
                    r.enabled(),
                    r.exception()));
        }
        return new PolicyEngine(
                PolicySnapshot.of(1, all), 10_000, JsonMapper.builder().build(), (_, _, _, _) -> {});
    }

    /** Whether some reader is shown a piece of some value after the change that was hidden from them before. */
    private static boolean shows(PolicyEngine before, PolicyEngine after, List<String> names, List<String> addresses) {
        for (String value : VALUES) {
            Map<String, String> headers = new HashMap<>();
            Map<String, Object> properties = new HashMap<>();
            names.forEach(name -> {
                headers.put(name, value);
                properties.put(name, value);
            });
            MessageContent message = new MessageContent(headers, properties, null, false, null);
            for (String address : addresses) {
                for (boolean clear : new boolean[] {false, true}) {
                    GovernContext reader = new GovernContext(null, address, clear);
                    GovernedMessage was = before.govern(reader, message, false);
                    GovernedMessage is = after.govern(reader, message, false);
                    for (String name : names) {
                        if (more(was.headers().get(name), is.headers().get(name))
                                || more(
                                        String.valueOf(was.properties().get(name)),
                                        String.valueOf(is.properties().get(name)))) {
                            return true;
                        }
                    }
                }
            }
        }
        return false;
    }

    private static boolean more(String was, String is) {
        return PIECES.stream().anyMatch(piece -> is.contains(piece) && !was.contains(piece));
    }

    @Test
    void whateverTheEngineShowsMoreOfAfterAChangeIsReported() {
        Rules rules = new Rules(3);
        List<String> names = NameSetTest.strings("ab", 3);
        List<String> addresses = new ArrayList<>(List.of("a", "b", "a.a", "a.b", "b.a", "b.b", "a.b.a", "b.b.a"));
        addresses.add(null);
        int shown = 0;
        for (int i = 0; i < 400; i++) {
            Map<UUID, RuleFacts> others = rules.others(i % 5);
            RuleFacts[] change = rules.change();
            if (shows(engine(with(change[0], others)), engine(with(change[1], others)), names, addresses)) {
                shown++;
                assertThat(MaskingExposure.of(change[0], change[1], others).any())
                        .as("%s to %s beside %s", change[0], change[1], others.values())
                        .isTrue();
            }
        }
        assertThat(shown).as("the generated changes do show things").isGreaterThan(80);
    }

    @Test
    void besideOneOtherRuleItIsReportedOnlyWhenSomeFieldIsHiddenLess() {
        Rules rules = new Rules(5);
        List<String> names = NameSetTest.strings("abc", 6);
        List<String> addresses = new ArrayList<>(NameSetTest.strings("abc.", 5));
        NameSetTest.strings("abc", 5).stream()
                .filter(words -> !words.isEmpty())
                .map(words -> String.join(".", words.split("")))
                .forEach(addresses::add);
        addresses.add(null);
        int exposing = 0;
        for (int i = 0; i < 1_000; i++) {
            Map<UUID, RuleFacts> others = rules.others(i % 2);
            RuleFacts[] change = rules.change();
            boolean expected = hiddenLess(change[0], change[1], others, names, addresses);
            exposing += expected ? 1 : 0;
            assertThat(MaskingExposure.of(change[0], change[1], others).any())
                    .as("%s to %s beside %s", change[0], change[1], others.values())
                    .isEqualTo(expected);
        }
        assertThat(exposing).isBetween(200, 900);
    }

    /** Every field there is, one by one: what hides a value in it before and after. */
    private static boolean hiddenLess(
            RuleFacts before,
            RuleFacts after,
            Map<UUID, RuleFacts> others,
            List<String> names,
            List<String> addresses) {
        List<RuleFacts> all = new ArrayList<>(Arrays.asList(before, after));
        all.addAll(others.values());
        Set<Integer> byName = new HashSet<>();
        for (String name : names) {
            byName.add(matching(
                    all,
                    r -> DestinationPattern.glob(r.selector()).matcher(name).matches()));
        }
        Set<Integer> byAddress = new HashSet<>();
        for (String address : addresses) {
            byAddress.add(matching(
                    all,
                    r -> r.destinationPattern() == null
                            || (address != null
                                    && DestinationPattern.compile(r.destinationPattern())
                                            .matcher(address)
                                            .matches())));
        }
        for (String target : List.of("HEADER", "PROPERTY")) {
            int here = matching(all, r -> r.target().equals(target) && r.enabled());
            for (int a : byAddress) {
                for (int n : byName) {
                    int matched = a & n & here;
                    if (less(all, matched & ~2, matched & ~1)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static int matching(List<RuleFacts> rules, Predicate<RuleFacts> matches) {
        int matched = 0;
        for (int i = 0; i < rules.size(); i++) {
            matched |= rules.get(i) != null && matches.test(rules.get(i)) ? 1 << i : 0;
        }
        return matched;
    }

    private static boolean less(List<RuleFacts> all, int before, int after) {
        Hiding was = decides(all, before);
        Hiding is = decides(all, after);
        if (was != null) {
            return is == null || !is.atLeast(was);
        }
        Set<DataClass> hidden = detected(all, before);
        return is == null
                ? !detected(all, after).containsAll(hidden)
                : hidden.stream().anyMatch(c -> !is.atLeast(Hiding.of(c, c.defaultAction())));
    }

    private static Hiding decides(List<RuleFacts> all, int matched) {
        return picked(all, matched).stream()
                .filter(r -> !r.exception())
                .min(RuleFacts.CONSULTED)
                .map(RuleFacts::hiding)
                .orElse(null);
    }

    private static Set<DataClass> detected(List<RuleFacts> all, int matched) {
        Set<DataClass> hidden =
                EnumSet.of(DataClass.CREDENTIAL, DataClass.PAN, DataClass.IBAN, DataClass.EMAIL, DataClass.PHONE);
        picked(all, matched).stream()
                .filter(RuleFacts::exception)
                .forEach(r -> hidden.remove(DataClass.valueOf(r.dataClass())));
        return hidden;
    }

    private static List<RuleFacts> picked(List<RuleFacts> all, int matched) {
        List<RuleFacts> picked = new ArrayList<>();
        for (int i = 0; i < all.size(); i++) {
            if ((matched & 1 << i) != 0) {
                picked.add(all.get(i));
            }
        }
        return picked;
    }
}
