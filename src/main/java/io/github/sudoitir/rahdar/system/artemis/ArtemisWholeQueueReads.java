package io.github.sudoitir.rahdar.system.artemis;

import io.github.sudoitir.openbroker.BrokerException;
import io.github.sudoitir.openbroker.artemis.ArtemisFilters;
import io.github.sudoitir.openbroker.messaging.MessageFilter;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.platform.broker.BrokerFailures;
import io.github.sudoitir.rahdar.platform.broker.WholeQueueReads;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import javax.management.MalformedObjectNameException;
import javax.management.ObjectName;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Artemis up to 2.44 counts what matches among the first {@code management-browse-page-size} messages of a queue. Its
 * paged {@code browse} looks at every message, so what a count misses is read with that. It is asked over management and
 * not over Core, where a browser that has to pass over many messages first looks like one with nothing to show.
 */
@Component
public class ArtemisWholeQueueReads implements WholeQueueReads {

    private static final int PAGE = 200;

    /** What the broker uses when the setting is not set. */
    private static final int DEFAULT_COUNTS_WITHIN = 200;

    private static final String ORIGIN = "_AMQ_ORIG_ADDRESS";

    /** Later than every message, for a filter that is wanted as a selector without a bound. */
    private static final Instant NO_BOUND = Instant.ofEpochMilli(Long.MAX_VALUE);

    private final ArtemisNodes nodes;

    public ArtemisWholeQueueReads(ArtemisNodes nodes) {
        this.nodes = nodes;
    }

    @Override
    public String system() {
        return ArtemisModule.SYSTEM;
    }

    @Override
    public OptionalInt countsWithin(UUID clusterId, UUID nodeId, String queue) {
        ArtemisNode client = nodes.on(clusterId, nodeId);
        ManagementResponse settings =
                client.execOnBroker("getAddressSettingsAsJSON(java.lang.String)", address(mbean(client, queue)));
        JsonNode parsed = settings.ok() ? client.parsed(settings) : null;
        if (parsed == null) {
            return OptionalInt.empty();
        }
        int within = parsed.path("managementBrowsePageSize").asInt(DEFAULT_COUNTS_WITHIN);
        return within < 0 ? OptionalInt.empty() : OptionalInt.of(within);
    }

    @Override
    public Set<String> ids(UUID clusterId, UUID nodeId, String queue, MessageFilter filter, int max) {
        ArtemisNode client = nodes.on(clusterId, nodeId);
        String mbean = mbean(client, queue);
        String selector = selector(filter);
        Set<String> ids = new LinkedHashSet<>();
        for (int page = 1; ids.size() < max; page++) {
            JsonNode rows = browse(client, mbean, page, selector);
            for (JsonNode row : rows) {
                if (ids.size() < max) {
                    ids.add(String.valueOf(row.path("messageID").asLong()));
                }
            }
            if (rows.size() < PAGE) {
                break;
            }
        }
        return ids;
    }

    @Override
    public Set<String> originsBeside(UUID clusterId, UUID nodeId, String queue, Set<String> known) {
        ArtemisNode client = nodes.on(clusterId, nodeId);
        String others = ORIGIN + " IS NOT NULL";
        if (!known.isEmpty()) {
            others += " AND " + ORIGIN + " NOT IN "
                    + known.stream()
                            .map(o -> "'" + o.replace("'", "''") + "'")
                            .collect(Collectors.joining(", ", "(", ")"));
        }
        Set<String> origins = new LinkedHashSet<>();
        for (JsonNode row : browse(client, mbean(client, queue), 1, others)) {
            String origin = row.path("StringProperties").path(ORIGIN).asString("");
            if (!origin.isEmpty()) {
                origins.add(origin);
            }
        }
        return origins;
    }

    private static JsonNode browse(ArtemisNode client, String mbean, int page, String selector) {
        ManagementResponse rows =
                client.single(ManagementRequest.exec(mbean, "browse(int,int,java.lang.String)", page, PAGE, selector));
        ArtemisNode.require(rows, "browse");
        return rows.value() == null ? client.mapper().createArrayNode() : rows.value();
    }

    /** The filter, in any dialect the driver takes, as the selector the broker takes. */
    private static String selector(MessageFilter filter) {
        try {
            return ArtemisFilters.producedAtOrBefore(Optional.of(filter), NO_BOUND)
                    .expression();
        } catch (BrokerException e) {
            throw BrokerFailures.translate(e);
        }
    }

    private static String mbean(ArtemisNode client, String queue) {
        return client.search(MBeanNames.queuePattern(client.resolveBrokerObjectName(), queue)).stream()
                .findFirst()
                .orElseThrow(() -> new NotFoundException("queue", queue));
    }

    private static String address(String queueMbean) {
        try {
            return ObjectName.unquote(ObjectName.getInstance(queueMbean).getKeyProperty("address"));
        } catch (MalformedObjectNameException e) {
            throw new IllegalStateException("Not a queue MBean: " + queueMbean, e);
        }
    }
}
