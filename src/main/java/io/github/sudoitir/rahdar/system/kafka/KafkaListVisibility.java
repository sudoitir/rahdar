package io.github.sudoitir.rahdar.system.kafka;

import io.github.sudoitir.openbroker.kafka.admin.KafkaKinds;
import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.rahdar.kernel.core.ListGap;
import io.github.sudoitir.rahdar.platform.broker.ListVisibility;
import io.github.sudoitir.rahdar.system.kafka.KafkaAdminReads.ListSight;
import io.github.sudoitir.rahdar.system.kafka.KafkaAdminReads.Sight;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * What Kafka leaves out of its lists for the account, and the ACL that shows it (ADR-0303). None of it is certain: an
 * account may see only what it was granted on a cluster that has nothing else.
 */
@Component
@RequiredArgsConstructor
class KafkaListVisibility implements ListVisibility {

    private static final String DESTINATIONS = ResourceClass.DESTINATION.name();
    private static final String SUBSCRIPTIONS = ResourceClass.SUBSCRIPTION.name();

    /** The lists that are short of a topic the account may not describe. */
    private static final List<String> OF_TOPICS =
            List.of(DESTINATIONS, SUBSCRIPTIONS, KafkaKinds.PARTITION.value(), KafkaKinds.GROUP_TOPIC.value());

    /**
     * With {@code allow.everyone.if.no.acl.found}, a first ACL on every name ends the access of everybody who had it
     * because no ACL named theirs. So no command is offered where only some names are refused.
     */
    private static final String RULED =
            "Describe on the %1$s whose own rules leave this account out. Do not grant it on"
                    + " every %2$s: where the cluster allows what no rule names, that would shut other accounts out.";

    private final KafkaAdminReads admin;

    @Override
    public String system() {
        return KafkaModule.SYSTEM;
    }

    @Override
    public Found find(UUID clusterId) {
        ListSight sight = admin.listSight(clusterId);
        List<Hidden> out = new ArrayList<>();
        if (sight.topics() != Sight.ALL) {
            out.add(new Hidden(OF_TOPICS, gap(sight.topics(), "topics", "topic", "--topic '*'")));
        }
        if (sight.groups() != Sight.ALL) {
            // Describe on the cluster would list every group too, but Kafka then refuses what the lists show of each.
            ListGap groups = sight.groups() == Sight.UNSURE
                    ? unsure("groups", KafkaAdminReads.GROUP_STATE)
                    : gap(sight.groups(), "groups", "group", "--group '*'");
            if (sight.everyGroupListed()) {
                // One group it may not read fails the read of them all, and the list keeps what was read before. The
                // pages and previews that read the groups themselves fail, so they need no gap.
                out.add(new Hidden(
                        List.of(SUBSCRIPTIONS),
                        new ListGap(
                                false,
                                "May be empty or out of date, because this account may not read every group",
                                groups.grant(),
                                groups.snippet())));
            } else {
                out.add(new Hidden(List.of(KafkaKinds.GROUP.value(), SUBSCRIPTIONS), groups));
                out.add(new Hidden(
                        List.of(READERS),
                        new ListGap(
                                false,
                                "This account may not see every group, so others may be affected",
                                groups.grant(),
                                groups.snippet())));
            }
        }
        if (sight.transactions() != Sight.ALL) {
            out.add(new Hidden(
                    List.of(KafkaKinds.TRANSACTIONAL_ID.value()),
                    sight.transactions() == Sight.UNSURE
                            ? unsure("transactions", KafkaAdminReads.TRANSACTION_STATE)
                            : gap(sight.transactions(), "transactions", "transactional id", "--transactional-id '*'")));
        }
        return new Found(out);
    }

    private static ListGap gap(Sight sight, String rows, String name, String resource) {
        String reason = "Shows only the " + rows + " this account may see";
        return sight == Sight.RULED
                ? new ListGap(false, reason, RULED.formatted(name + "s", name), null)
                : new ListGap(false, reason, "Describe on every " + name, command(resource));
    }

    /** What tells whether any are hidden is a right on the topic they are kept in, which some rule already is on. */
    private static ListGap unsure(String rows, String stateTopic) {
        return new ListGap(
                false,
                "There may be " + rows + " this account cannot see",
                "Describe on the topic " + stateTopic + ", which shows whether there are any",
                command("--topic " + stateTopic));
    }

    private static String command(String resource) {
        return "kafka-acls.sh --bootstrap-server <host:port> --add --allow-principal User:<account>"
                + " --operation Describe " + resource;
    }
}
