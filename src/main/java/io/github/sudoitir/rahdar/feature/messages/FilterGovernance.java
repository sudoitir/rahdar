package io.github.sudoitir.rahdar.feature.messages;

import io.github.sudoitir.rahdar.feature.messages.ColumnCatalogue.Column;
import io.github.sudoitir.rahdar.feature.messages.FilterAst.Predicate;
import io.github.sudoitir.rahdar.feature.messages.FilterAst.Term;
import io.github.sudoitir.rahdar.platform.broker.BrowsedMessage;
import io.github.sudoitir.rahdar.platform.governance.ContentPolicy;
import io.github.sudoitir.rahdar.platform.governance.GovernContext;
import io.github.sudoitir.rahdar.platform.governance.GovernedMessage;
import io.github.sudoitir.rahdar.platform.governance.Location;
import io.github.sudoitir.rahdar.platform.governance.MessageContent;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * The content policy applied to a filter (ADR-0241): a predicate on a field a masking rule covers is refused for a
 * caller without clear access, and what remains is evaluated over the masked copy, so a predicate is never an oracle
 * for a value the caller would only see masked. The SQL console's governance and a log's browse and tail share it.
 */
@Component
@RequiredArgsConstructor
public class FilterGovernance {

    private static final String HEADER_CORRELATION_ID = "correlationId";
    private static final String HEADER_GROUP_ID = "groupId";
    private static final String HEADER_USER_ID = "userId";
    private static final String HEADER_REPLY_TO = "replyTo";

    /** A log record's key is governed as a header of this name. */
    static final String KEY_HEADER = "key";

    /** The catalogue columns that are message headers, by the header name the policy knows them as. */
    private static final Map<Column, String> HEADER_COLUMNS = Map.of(
            Column.CORRELATION_ID, HEADER_CORRELATION_ID,
            Column.GROUP_ID, HEADER_GROUP_ID,
            Column.USER_ID, HEADER_USER_ID,
            Column.REPLY_TO, HEADER_REPLY_TO);

    private final ContentPolicy policy;

    /** Whether the current caller holds {@code message:clear} on every address the pattern can match. Request thread only. */
    public boolean clearAccess(UUID clusterId, String addressPattern) {
        return policy.mayClear(clusterId, addressPattern);
    }

    /**
     * The message a residual predicate is evaluated against for a caller without clear access: the masked
     * copy, so a body search cannot confirm a value the caller would only ever see masked.
     */
    public BrowsedMessage forEvaluation(UUID clusterId, String address, BrowsedMessage m) {
        GovernedMessage g = policy.govern(GovernContext.masked(clusterId, address), MessageService.content(m));
        Map<String, String> strings = new LinkedHashMap<>();
        Map<String, Long> ints = new LinkedHashMap<>();
        Map<String, Long> longs = new LinkedHashMap<>();
        Map<String, Double> doubles = new LinkedHashMap<>();
        Map<String, Boolean> booleans = new LinkedHashMap<>();
        g.properties().forEach((name, value) -> {
            if (value == null) {
                return;
            }
            switch (value) {
                case Long l when m.intProperties().containsKey(name) -> ints.put(name, l);
                case Long l when m.longProperties().containsKey(name) -> longs.put(name, l);
                case Double d -> doubles.put(name, d);
                case Boolean b -> booleans.put(name, b);
                default -> strings.put(name, String.valueOf(value));
            }
        });
        return new BrowsedMessage(
                m.messageId(),
                m.type(),
                m.durable(),
                m.priority(),
                m.timestamp(),
                m.expiration(),
                m.size(),
                g.headers().get(HEADER_GROUP_ID),
                g.headers().get(HEADER_CORRELATION_ID),
                g.headers().get(HEADER_REPLY_TO),
                g.headers().get(HEADER_USER_ID),
                g.body(),
                m.bodyEncoding(),
                m.bodyCompression(),
                m.contentType(),
                m.bodyTruncated(),
                m.observedLimitBytes(),
                strings,
                ints,
                longs,
                doubles,
                booleans,
                g.decoded(),
                g.decodedKey(),
                m.binaryProperties());
    }

    /** A log record's key as a caller without clear access may see it: masked when a rule classifies it. */
    public String governedKey(UUID clusterId, String address, String key) {
        if (key == null) {
            return null;
        }
        GovernedMessage governed = policy.govern(
                GovernContext.masked(clusterId, address),
                new MessageContent(Map.of(KEY_HEADER, key), Map.of(), "", false, null, null, null));
        return governed.headers().get(KEY_HEADER);
    }

    /** The first field a predicate names that a masking rule covers, or null. */
    public String maskedField(Predicate where) {
        return maskedField(FilterAst.terms(where));
    }

    /** The first of these terms that a masking rule covers, or null. */
    public String maskedField(List<Term> terms) {
        for (Term term : terms) {
            String field = classifiedField(term);
            if (field != null) {
                return field;
            }
        }
        return null;
    }

    /** Refuses a predicate that names a masked field, unless the caller holds clear access. */
    public void guard(UUID clusterId, String addressPattern, Predicate where) {
        String field = maskedField(where);
        if (field != null && !clearAccess(clusterId, addressPattern)) {
            throw new FilterMaskedFieldException(field);
        }
    }

    private String classifiedField(Term term) {
        return switch (term) {
            case Term.PropertyTerm(var name) -> policy.classifies(Location.PROPERTY, name) ? "props." + name : null;
            case Term.JsonTerm(var path) -> policy.classifies(Location.BODY, path) ? "body->>'" + path + "'" : null;
            case Term.ColumnTerm(var column) -> {
                String header = column == Column.KEY ? KEY_HEADER : HEADER_COLUMNS.get(column);
                yield header != null && policy.classifies(Location.HEADER, header) ? column.sqlName() : null;
            }
            case Term.CaseFold(var inner, var _) -> classifiedField(inner);
            case Term.MatchRank _ -> null;
        };
    }
}
