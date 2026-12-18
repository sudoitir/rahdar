package io.github.sudoitir.rahdar.system.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.sudoitir.rahdar.system.kafka.web.KafkaViews.Acl;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Effective access follows Kafka's rules: deny wins, READ implies DESCRIBE, prefixes and wildcards cover. */
class KafkaAclAccessTest {

    private static Acl acl(String principal, String operation, String permission, String pattern, String name) {
        return new Acl(principal, "*", operation, permission, "topic", pattern, name);
    }

    @Test
    void readAlsoAllowsDescribe() {
        List<Acl> acls = List.of(acl("User:app", "read", "allow", "literal", "orders"));

        assertThat(KafkaAclAccess.allowed(acls, "User:app", "topic", "orders")).containsExactly("describe", "read");
        assertThat(KafkaAclAccess.allowed(acls, "User:other", "topic", "orders"))
                .isEmpty();
    }

    @Test
    void removingAReadWhileAnotherRuleStillGrantsDescribeSaysSo() {
        Acl read = acl("User:app", "read", "allow", "literal", "orders");
        Acl describe = acl("User:app", "describe", "allow", "literal", "orders");

        List<String> notes = KafkaAclAccess.explainRemoval(read, List.of(describe), "User:app", "topic", "orders");

        assertThat(notes)
                .containsExactly("User:app keeps DESCRIBE on topic orders: allow DESCRIBE for User:app on"
                        + " topic orders still grants it.");
    }

    @Test
    void removingADenyIsSaidToGiveAccess() {
        Acl deny = acl("User:app", "write", "deny", "literal", "orders");
        Acl allow = acl("User:app", "all", "allow", "literal", "orders");

        assertThat(KafkaAclAccess.explainRemoval(deny, List.of(allow), "User:app", "topic", "orders"))
                .containsExactly("Removing this deny rule gives User:app WRITE on topic orders.");
    }

    @Test
    void aRemovalThatDecidedNothingForThePrincipalSaysNothing() {
        Acl read = acl("User:app", "read", "allow", "literal", "orders");

        assertThat(KafkaAclAccess.explainRemoval(read, List.of(), "User:other", "topic", "orders"))
                .isEmpty();
        assertThat(KafkaAclAccess.explainRemoval(read, List.of(), "User:app", "topic", "orders"))
                .isEmpty();
    }

    @Test
    void aDenyWinsOverAnAllow() {
        List<Acl> acls = List.of(
                acl("User:app", "all", "allow", "prefixed", "ord"),
                acl("User:app", "write", "deny", "literal", "orders"));

        assertThat(KafkaAclAccess.allowed(acls, "User:app", "topic", "orders"))
                .doesNotContain("write")
                .contains("read");
        assertThat(KafkaAclAccess.denied(acls, "User:app", "topic", "orders", "write"))
                .isTrue();
        assertThat(KafkaAclAccess.allowed(acls, "User:app", "topic", "payments"))
                .isEmpty();
    }

    @Test
    void theWildcardPrincipalCoversEveryUser() {
        List<Acl> acls = List.of(acl("User:*", "describe", "allow", "literal", "*"));

        assertThat(KafkaAclAccess.allowed(acls, "User:anyone", "topic", "x")).containsExactly("describe");
    }

    @Test
    void anAclThatIsNotKafkaIsRefused() {
        Acl noPrincipalType = acl("app", "read", "allow", "literal", "t");
        Acl unknownOperation = acl("User:a", "fly", "allow", "literal", "t");
        assertThatThrownBy(() -> KafkaAclAccess.normalised(noPrincipalType))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> KafkaAclAccess.normalised(unknownOperation))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(KafkaAclAccess.normalised(acl("User:a", "READ", "ALLOW", "LITERAL", "t"))
                        .operation())
                .isEqualTo("read");
    }
}
