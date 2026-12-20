package io.github.sudoitir.rahdar.feature.sql;

import io.github.sudoitir.rahdar.feature.messages.FilterAst;
import io.github.sudoitir.rahdar.feature.messages.FilterAst.Term;
import io.github.sudoitir.rahdar.feature.messages.FilterGovernance;
import io.github.sudoitir.rahdar.feature.sql.QueryResult.Row;
import io.github.sudoitir.rahdar.platform.broker.BrowsedMessage;
import io.github.sudoitir.rahdar.platform.governance.ContentPolicy;
import io.github.sudoitir.rahdar.platform.governance.GovernContext;
import io.github.sudoitir.rahdar.platform.governance.GovernedMessage;
import io.github.sudoitir.rahdar.platform.governance.MessageContent;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * The content policy applied to the SQL console (sql-console spec): governed result rows, residual
 * predicates evaluated over masked content, and a refusal for predicates on masked fields.
 */
@Component
public class SqlGovernance {

    private static final String HEADER_CORRELATION_ID = "correlationId";
    private static final String HEADER_GROUP_ID = "groupId";
    private static final String HEADER_USER_ID = "userId";
    private static final String HEADER_REPLY_TO = "replyTo";
    private static final String HEADER_KEY = "key";

    private final ContentPolicy policy;
    private final FilterGovernance filter;

    public SqlGovernance(ContentPolicy policy) {
        this.policy = policy;
        this.filter = new FilterGovernance(policy);
    }

    /**
     * Whether the current caller holds {@code message:clear} on every queue the pattern can match. Only
     * meaningful on a request thread.
     */
    public boolean clearAccess(UUID clusterId, String subscriptionPattern) {
        return policy.mayClear(clusterId, subscriptionPattern);
    }

    /** The query text with the values a masking rule covers masked, for the audit record. */
    public String maskedText(String text) {
        return policy.governText(text);
    }

    /** A result row as the caller may see it. */
    public GovernedMessage govern(UUID clusterId, boolean clearAccess, Row row) {
        return policy.govern(new GovernContext(clusterId, row.destination(), clearAccess), content(row));
    }

    /** Content that is not a row, such as one sampled value, as the caller may see it. */
    public GovernedMessage governContent(
            UUID clusterId, String destination, boolean clearAccess, MessageContent content) {
        return policy.govern(new GovernContext(clusterId, destination, clearAccess), content);
    }

    /** A row as Rahdar may store it: masked for everyone, with sealable originals collected. */
    public GovernedMessage forStorage(UUID clusterId, Row row) {
        return forStorage(clusterId, row.destination(), content(row));
    }

    public GovernedMessage forStorage(UUID clusterId, String address, MessageContent content) {
        return policy.governForStorage(clusterId, address, content);
    }

    /** The row with its headers, properties and body replaced by {@code content}'s. */
    static Row withContent(Row row, MessageContent content) {
        return new Row(
                row.nodeId(),
                row.nodeName(),
                row.subscription(),
                row.destination(),
                row.messageId(),
                row.messageType(),
                row.durable(),
                row.priority(),
                row.timestamp(),
                row.expiration(),
                row.size(),
                row.jmsType(),
                content.headers().get(HEADER_CORRELATION_ID),
                content.headers().get(HEADER_GROUP_ID),
                content.headers().get(HEADER_USER_ID),
                content.headers().get(HEADER_REPLY_TO),
                content.body(),
                row.bodyTruncated(),
                row.bodyBase64(),
                row.bodyCompression(),
                content.properties(),
                row.source(),
                row.observedAt(),
                row.lastSeenAt(),
                row.origin(),
                row.sourceMessageId(),
                row.log(),
                content.decoded() != null ? content.decoded() : row.decoded(),
                content.decodedKey() != null ? content.decodedKey() : row.decodedKey(),
                content.headers().getOrDefault(HEADER_KEY, row.key()));
    }

    static MessageContent content(Row row) {
        Map<String, String> headers = new HashMap<>();
        headers.put(HEADER_CORRELATION_ID, row.correlationId());
        headers.put(HEADER_GROUP_ID, row.groupId());
        headers.put(HEADER_USER_ID, row.userId());
        headers.put(HEADER_REPLY_TO, row.replyTo());
        if (row.key() != null) {
            headers.put(HEADER_KEY, row.key());
        }
        return new MessageContent(
                headers, row.properties(), row.body(), row.bodyBase64(), null, row.decoded(), row.decodedKey());
    }

    /**
     * The message a residual predicate is evaluated against for a caller without clear access: the masked
     * copy, so a body search cannot confirm a value the caller would only ever see masked.
     */
    public BrowsedMessage forEvaluation(UUID clusterId, String address, BrowsedMessage m) {
        return filter.forEvaluation(clusterId, address, m);
    }

    /**
     * Refuse a query whose predicate or ordering names a field a masking rule covers, unless the caller holds
     * clear access. Ordering counts: sorting by a masked value reveals how the hidden values compare.
     */
    public void guardPredicates(UUID clusterId, QueryAst ast) {
        String field = maskedField(ast);
        if (field != null && !clearAccess(clusterId, ast.subscriptionPattern())) {
            throw new GovernanceRefusedException(field);
        }
    }

    /**
     * {@link #guardPredicates} for every cluster a search reads, each by the caller's own access to it: clear access
     * on one cluster does not excuse a masked field on another. The refusal names the field and the first cluster
     * that fails. {@code clusters} maps each cluster's id to the name the refusal gives it.
     */
    public void guardEach(Map<UUID, String> clusters, QueryAst ast) {
        String field = maskedField(ast);
        if (field == null) {
            return;
        }
        clusters.forEach((id, name) -> {
            if (!clearAccess(id, ast.subscriptionPattern())) {
                throw new GovernanceRefusedException(field, name);
            }
        });
    }

    /**
     * The first field a predicate, a grouping or an ordering names that a masking rule covers, or null. Grouping
     * counts like ordering does: a count per value of a masked field lists the values.
     */
    public String maskedField(QueryAst ast) {
        List<Term> terms = new ArrayList<>();
        terms.addAll(FilterAst.terms(ast.where()));
        terms.addAll(ast.groupBy());
        if (ast.orderBy() != null) {
            ast.orderBy().forEach(order -> terms.add(order.term()));
        }
        return filter.maskedField(terms);
    }

    /**
     * An index query that names a masked field says so (message-index spec): the index holds the masked value,
     * so the predicate compares masked text. Only a caller with clear access reaches this; others were refused.
     */
    public QueryPlan withAtRestNotice(QueryPlan plan) {
        if (plan.resolvedSource() != QueryAst.Source.INDEX) {
            return plan;
        }
        String field = maskedField(plan.ast());
        if (field == null) {
            return plan;
        }
        List<QueryPlan.Notice> notices = new ArrayList<>(plan.notices());
        notices.add(new QueryPlan.Notice(
                QueryPlan.Notice.Kind.MASKED_AT_REST,
                "The index stores " + field + " masked, so this predicate compares masked text and cannot match an"
                        + " original value. Query the live broker to match the originals."));
        return new QueryPlan(
                plan.ast(),
                plan.resolvedSource(),
                plan.targets(),
                plan.selector(),
                plan.requiresScan(),
                plan.pushedDown(),
                plan.scanned(),
                plan.estimatedMessagesExamined(),
                plan.effectiveLimit(),
                plan.captured(),
                List.copyOf(notices));
    }
}
