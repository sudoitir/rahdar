package io.github.sudoitir.rahdar.system.artemis;

import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.rahdar.kernel.core.ListGap;
import io.github.sudoitir.rahdar.platform.broker.BrokerConnectionException;
import io.github.sudoitir.rahdar.platform.broker.BrokerConnectionException.Kind;
import io.github.sudoitir.rahdar.platform.broker.ListVisibility;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterNode;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.UnaryOperator;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * The diverts and bridges an Artemis node leaves out of its lists for the account, and a queue list it refuses (ADR-0304).
 *
 * <p>A broker guards each divert and bridge on its own, by {@code management.xml} or, with its other MBean server, by the
 * {@code view} permission of {@code broker.xml}, and a list drops what it could not read. The broker's own
 * {@code DivertNames} and {@code BridgeNames} are cut by neither, so a name there with no readable row is hidden. One
 * request asks a node all of it; a refused row costs a second one, which reads the rows one by one.
 */
@Component
@RequiredArgsConstructor
class ArtemisListVisibility implements ListVisibility {

    /** Longer than a divert or a bridge takes to appear in or leave both of the reads that are compared. */
    private static final Duration SETTLE = Duration.ofSeconds(1);

    /** How many rows one request reads. */
    private static final int AT_ONCE = 100;

    /**
     * What is routed, and how it is read and granted. The attribute beside the name is a boolean, which takes a right
     * ({@code is*}) of its own that a whole row needs too.
     */
    private enum Route {
        DIVERT(
                "DivertNames",
                MBeanNames::divertsPattern,
                "UniqueName",
                "Exclusive",
                "subcomponent=diverts",
                "mops.divert.#"),
        BRIDGE("BridgeNames", MBeanNames::bridgesPattern, "Name", "Started", "component=bridges", "mops.bridges.#");

        private final String names;
        private final UnaryOperator<String> pattern;
        private final String name;
        private final String flag;
        private final String key;
        private final String address;

        Route(String names, UnaryOperator<String> pattern, String name, String flag, String key, String address) {
            this.names = names;
            this.pattern = pattern;
            this.name = name;
            this.flag = flag;
            this.key = key;
            this.address = address;
        }
    }

    /**
     * What a node hides of one kind of route.
     *
     * @param hidden the routes, by name or, where the names were refused, by object name
     * @param unsure whether there may be some, because the names were refused as well
     * @param byView whether {@code broker.xml} decides it and not {@code management.xml}
     */
    private record Seen(Set<String> hidden, boolean unsure, boolean byView) {

        private static final Seen ALL = new Seen(Set.of(), false, false);
    }

    /** What a node said: its routes, and the refusal of its queue list, or null. */
    private record Look(Map<Route, Seen> routes, String queuesRefused) {}

    private final ArtemisNodes nodes;
    private final ClusterDirectory directory;

    @Override
    public String system() {
        return ArtemisModule.SYSTEM;
    }

    @Override
    public Found find(UUID clusterId) {
        List<Hidden> out = new ArrayList<>();
        Set<UUID> silent = new HashSet<>();
        BrokerConnectionException failure = null;
        List<ClusterNode> serving = serving(clusterId);
        for (ClusterNode node : serving) {
            try {
                out.addAll(on(node, nodes.on(clusterId, node.getId())));
            } catch (BrokerConnectionException e) {
                switch (e.kind()) {
                    // A node that is down or refuses the account as a whole must not keep the others from being judged.
                    // The lists say it themselves, from their own read or the node's last probe.
                    case UNREACHABLE, CREDENTIALS_REJECTED, NOT_AUTHORIZED -> {
                        silent.add(node.getId());
                        failure = e;
                    }
                    default -> throw e;
                }
            }
        }
        if (failure != null && silent.size() == serving.size()) {
            throw failure;
        }
        return new Found(out, silent);
    }

    /** One endpoint of each pair: the active one, and none of a pair that only stands by. */
    private List<ClusterNode> serving(UUID clusterId) {
        Map<String, ClusterNode> perNodeId = new LinkedHashMap<>();
        for (ClusterNode n : directory.nodes(clusterId)) {
            if (n.getManagementUrl() != null && !Boolean.FALSE.equals(n.getActive())) {
                String key = n.getNativeNodeId() != null ? n.getNativeNodeId() : "id:" + n.getId();
                perNodeId.merge(key, n, (kept, other) -> Boolean.TRUE.equals(other.getActive()) ? other : kept);
            }
        }
        return List.copyOf(perNodeId.values());
    }

    private static List<Hidden> on(ClusterNode node, ArtemisNode client) {
        String broker = client.resolveBrokerObjectName();
        Look look = look(client, broker);
        if (look.routes().values().stream().anyMatch(s -> !s.hidden().isEmpty())) {
            pause();
            look = both(look, look(client, broker));
        }
        List<Hidden> out = new ArrayList<>();
        ListGap routes = routes(node.getName(), look.routes());
        if (routes != null) {
            out.add(new Hidden(List.of(ResourceClass.ROUTE.name()), routes, node.getId()));
        }
        if (look.queuesRefused() != null) {
            out.add(new Hidden(
                    List.of(ResourceClass.SUBSCRIPTION.name()),
                    queues(node.getName(), look.queuesRefused()),
                    node.getId()));
        }
        return out;
    }

    // ---- what the node says -------------------------------------------------------------------------------------

    private static Look look(ArtemisNode client, String broker) {
        List<ManagementRequest> asked = new ArrayList<>();
        // The names before the rows: a route made between the two is then no difference.
        for (Route route : Route.values()) {
            asked.add(ManagementRequest.read(broker, route.names));
        }
        for (Route route : Route.values()) {
            asked.add(ManagementRequest.read(route.pattern.apply(broker), route.name, route.flag));
        }
        asked.add(ManagementRequest.exec(broker, ArtemisFlowSampler.LIST_QUEUES, ListRows.ALL, 1, 1));
        List<ManagementResponse> answers = client.batch(asked);
        if (answers.size() != asked.size()) {
            throw new BrokerConnectionException(Kind.BAD_RESPONSE, "The broker returned an incomplete response.");
        }
        Map<Route, Seen> routes = new EnumMap<>(Route.class);
        for (Route route : Route.values()) {
            ManagementResponse names = answers.get(route.ordinal());
            ManagementResponse rows = answers.get(Route.values().length + route.ordinal());
            routes.put(route, seen(client, broker, route, names, rows));
        }
        ManagementResponse queues = answers.getLast();
        return new Look(routes, refused(queues) ? queues.error() : null);
    }

    private static Seen seen(
            ArtemisNode client, String broker, Route route, ManagementResponse names, ManagementResponse rows) {
        Set<String> known = refused(names) ? null : new HashSet<>();
        if (known != null) {
            JsonNode listed = names.attribute(route.names);
            if (listed != null) {
                listed.forEach(n -> known.add(n.asString()));
            }
        }
        Set<String> readable = new HashSet<>();
        Set<String> unreadable = new HashSet<>();
        // By view, a broker leaves out of a search what the account may not see, and says nothing.
        boolean byView = true;
        if (refused(rows)) {
            byView = byView(rows.error());
            readOneByOne(client, broker, route, readable, unreadable);
        } else if (rows.ok()) {
            rows.value().forEach(row -> readable.add(row.path(route.name).asString()));
        }
        if (known != null) {
            known.removeAll(readable);
            return known.isEmpty() ? Seen.ALL : new Seen(known, false, byView);
        }
        if (!unreadable.isEmpty()) {
            return new Seen(unreadable, false, byView);
        }
        return byView(names.error()) ? new Seen(Set.of(), true, true) : Seen.ALL;
    }

    private static void readOneByOne(
            ArtemisNode client, String broker, Route route, Set<String> readable, Set<String> unreadable) {
        List<String> found = client.search(route.pattern.apply(broker));
        for (int from = 0; from < found.size(); from += AT_ONCE) {
            List<String> some = found.subList(from, Math.min(found.size(), from + AT_ONCE));
            List<ManagementResponse> answers = client.batch(some.stream()
                    .map(name -> ManagementRequest.read(name, route.name, route.flag))
                    .toList());
            for (int i = 0; i < answers.size(); i++) {
                if (refused(answers.get(i))) {
                    unreadable.add(some.get(i));
                } else if (answers.get(i).ok()) {
                    readable.add(answers.get(i).attribute(route.name).asString());
                }
            }
        }
    }

    /**
     * Whether the account was refused. A pattern that matches nothing is not found, which is an answer too; any other
     * failure says nothing of the account.
     */
    private static boolean refused(ManagementResponse answer) {
        if (answer.ok() || answer.status() == 404) {
            return false;
        }
        String error = answer.error() == null ? "" : answer.error();
        if (answer.status() == 403 || error.contains("not authorized to access") || byView(error)) {
            return true;
        }
        throw new BrokerConnectionException(Kind.BAD_RESPONSE, "The broker did not answer what its lists leave out.");
    }

    /** Whether the refusal names an address of the management operations, which is how {@code broker.xml} guards them. */
    private static boolean byView(String error) {
        return error != null && error.contains("mops.");
    }

    /** What two looks agree on: a route that was being made or deleted during one of them is not hidden. */
    private static Look both(Look first, Look second) {
        Map<Route, Seen> routes = new EnumMap<>(Route.class);
        second.routes().forEach((route, seen) -> {
            Set<String> hidden = new HashSet<>(seen.hidden());
            hidden.retainAll(first.routes().get(route).hidden());
            routes.put(route, new Seen(hidden, seen.unsure(), seen.byView()));
        });
        return new Look(routes, second.queuesRefused());
    }

    private static void pause() {
        try {
            Thread.sleep(SETTLE);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("The look at the routes was interrupted.", e);
        }
    }

    // ---- how it is said -----------------------------------------------------------------------------------------

    private static final String THESE_ROUTES = "these routes";

    /** Only the closest match counts on a broker, so a new one takes the access of every role it does not list. */
    private static final String MANAGEMENT_NOTE = """
            <!-- etc/management.xml: add the account's role to these entries. Change the match with this key where there is
                 one, else the match without a key: a new match would shut out the roles it does not list. -->""";

    private static final String VIEW_NOTE = """
            <!-- etc/broker.xml, in security-settings: only the closest match counts, for every permission type at once. So
                 list every role that has each type today, and leave out a type that no role has. -->""";

    private static final String ROLES_OF_TODAY = "ROLES-OF-TODAY";

    private static final String ROLES = ROLES_OF_TODAY + ",ROLE-OF-THE-ACCOUNT";

    private static ListGap routes(String node, Map<Route, Seen> routes) {
        int hidden = routes.values().stream().mapToInt(s -> s.hidden().size()).sum();
        List<Route> unsure =
                routes.keySet().stream().filter(r -> routes.get(r).unsure()).toList();
        if (hidden == 0 && unsure.isEmpty()) {
            return null;
        }
        if (hidden == 0) {
            List<String> addresses = new ArrayList<>();
            unsure.forEach(r -> {
                addresses.add("mops.broker.get" + r.names);
                addresses.add(r.address);
            });
            return new ListGap(
                    false,
                    "There may be routes on " + node + " that this account cannot see",
                    grant(true, THESE_ROUTES),
                    view(addresses));
        }
        List<Route> lacking = routes.keySet().stream()
                .filter(r -> !routes.get(r).hidden().isEmpty())
                .toList();
        boolean byView = lacking.stream().anyMatch(r -> routes.get(r).byView());
        return new ListGap(
                true,
                (hidden == 1 ? "1 route on " + node + " is" : hidden + " routes on " + node + " are")
                        + " hidden from this account",
                grant(byView, THESE_ROUTES),
                byView
                        ? view(lacking.stream().map(r -> r.address).toList())
                        : management(lacking.stream()
                                .map(r -> match(" key=\"" + r.key + "\"", "get*", "is*"))
                                .toList()));
    }

    private static ListGap queues(String node, String refusal) {
        boolean byView = byView(refusal);
        return new ListGap(
                true,
                node + " does not let this account list its queues",
                grant(byView, "listQueues"),
                byView ? view(List.of("mops.broker.listQueues")) : management(List.of(match("", "listQueues"))));
    }

    private static String grant(boolean byView, String what) {
        return byView
                ? "View on " + what + " for the account's role in etc/broker.xml, beside the roles that have it today"
                : "Access to " + what
                        + " for the account's role in etc/management.xml, beside the roles that have it today";
    }

    private static String management(List<String> matches) {
        return MANAGEMENT_NOTE + "\n" + String.join("\n", matches);
    }

    private static String match(String key, String... methods) {
        StringBuilder out = new StringBuilder("<match domain=\"" + MBeanNames.DOMAIN + "\"" + key + ">\n");
        for (String method : methods) {
            out.append("   <access method=\"")
                    .append(method)
                    .append("\" roles=\"")
                    .append(ROLES)
                    .append("\"/>\n");
        }
        return out.append("</match>").toString();
    }

    private static String view(List<String> addresses) {
        StringBuilder out = new StringBuilder(VIEW_NOTE);
        for (String address : addresses) {
            out.append("\n<security-setting match=\"")
                    .append(address)
                    .append("\">\n   <permission type=\"view\" roles=\"")
                    .append(ROLES)
                    .append("\"/>");
            // An entry for a single read has nothing to edit; one for the objects themselves would take it away.
            if (address.endsWith("#")) {
                out.append("\n   <permission type=\"edit\" roles=\"")
                        .append(ROLES_OF_TODAY)
                        .append("\"/>");
            }
            out.append("\n</security-setting>");
        }
        return out.toString();
    }
}
