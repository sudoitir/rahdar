package io.github.sudoitir.rahdar.feature.sql.web;

import io.github.sudoitir.rahdar.feature.sql.EstatePlan;
import io.github.sudoitir.rahdar.feature.sql.FieldSampler;
import io.github.sudoitir.rahdar.feature.sql.MessageVerifier;
import io.github.sudoitir.rahdar.feature.sql.RunningSearches;
import io.github.sudoitir.rahdar.feature.sql.SavedQueryService;
import io.github.sudoitir.rahdar.feature.sql.SearchCursors;
import io.github.sudoitir.rahdar.feature.sql.SqlSearchService;
import io.github.sudoitir.rahdar.feature.sql.SqlSyntaxException;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.FieldsRequest;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.FieldsView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.PlanRequest;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.QueryAcceptedView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.QueryRequest;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.SearchCatalogueView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.SearchPlanView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.VerifyRequest;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.VerifyView;
import io.github.sudoitir.rahdar.kernel.core.Ids;
import io.github.sudoitir.rahdar.kernel.stream.StreamTickets;
import io.github.sudoitir.rahdar.platform.broker.ResourceIds;
import java.time.Instant;
import java.util.Locale;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/**
 * Message search across the estate (ADR-0273), read only: the dialect can express no mutation, and acting on a result
 * row goes back through the message operations, which already carry the dry run, the bulk cap and the audit record.
 *
 * <p>{@code /plan} contacts no broker and is safe to call while the operator types. {@code /query} is the one that
 * costs a broker something, so it refuses before anything is read; the text is in its body, never in a URL.
 */
@RestController
@RequestMapping("/sql")
@RequiredArgsConstructor
public class SqlController {

    /** What a ticket from {@code /sql/query} stands for: a search to run once, or to run and follow. */
    public static final String KIND_QUERY = "sql.query";

    public static final String KIND_TAIL = "sql.tail";

    /** A ticket of the estate belongs to no cluster; the store wants one, so it holds this. */
    public static final UUID ESTATE = new UUID(0L, 0L);

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final SqlSearchService search;
    private final SqlViewMapper mapper;
    private final MessageVerifier verifier;
    private final FieldSampler sampler;
    private final RunningSearches running;
    private final StreamTickets tickets;
    private final SavedQueryService saved;
    private final SearchCursors cursors;

    /** What the stream needs to run the search again under the caller's own permissions. */
    public record Ticketed(
            UUID queryId,
            String query,
            String mode,
            java.util.List<UUID> only,
            UUID parentId,
            java.util.Map<String, Long> skips,
            long pinnedAt) {

        public Ticketed {
            skips = skips == null ? java.util.Map.of() : skips;
        }

        /** The instant the first run of this search took as now, or null when none was recorded. */
        public Instant pinned() {
            return pinnedAt <= 0 ? null : Instant.ofEpochMilli(pinnedAt);
        }
    }

    /** Parse, validate and cost a search without running it. Answers 200 for an invalid text too. */
    @PostMapping("/plan")
    public SearchPlanView plan(@RequestBody PlanRequest request) {
        return switch (search.plan(request.query())) {
            case SqlSearchService.Planned.Valid valid -> mapper.toPlanView(valid.plan());
            case SqlSearchService.Planned.Invalid invalid -> mapper.toPlanView(invalid);
        };
    }

    /**
     * Accept a search and hand back a reference to open as a stream (ADR-0064). Every refusal is made here, before
     * anything is read, as a problem the editor can render.
     */
    @PostMapping("/query")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public QueryAcceptedView query(@RequestBody QueryRequest request) {
        boolean tail = "TAIL".equals(mode(request));
        String text = textOf(request);
        SearchCursors.Continuation after = continuationOf(request, text, tail);
        long pinnedAt = after == null ? System.currentTimeMillis() : after.pinnedAt();
        EstatePlan plan = search.prepare(text, tail, Instant.ofEpochMilli(pinnedAt));
        UUID queryId = Ids.v7();
        String payload = JSON.writeValueAsString(new Ticketed(
                queryId,
                text,
                mode(request),
                request.only(),
                request.parentId(),
                after == null ? java.util.Map.of() : after.delivered(),
                pinnedAt));
        UUID ticket = tickets.issue(ESTATE, tail ? KIND_TAIL : KIND_QUERY, payload, tickets.currentOwner());
        return new QueryAcceptedView(
                queryId, ticket, Instant.now().plusSeconds(60).toString(), mapper.toPlanView(plan));
    }

    /** The text to run: the request's own, or a saved search's stored text, read under the caller's permissions. */
    private String textOf(QueryRequest request) {
        boolean hasText = request.query() != null && !request.query().isBlank();
        if (hasText == (request.savedId() != null)) {
            throw new SqlSyntaxException("Send exactly one of query and savedId.", request.query());
        }
        return hasText ? request.query() : saved.textToRun(request.savedId());
    }

    /** Where an earlier run of this very search stopped; null for a first run. A tail has no next page. */
    private SearchCursors.Continuation continuationOf(QueryRequest request, String text, boolean tail) {
        if (request.after() == null || request.after().isBlank()) {
            return null;
        }
        if (tail) {
            throw new SqlSyntaxException("A live tail has no next rows to load.", text);
        }
        return cursors.redeem(tickets.currentOwner(), text, request.after());
    }

    /** A message id travels as text, since an ActiveMQ Classic id is more than a JSON number holds exactly. */
    private static long messageId(String text) {
        try {
            return Long.parseLong(text);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("messageId is not a message id: " + text, e);
        }
    }

    private static String mode(QueryRequest request) {
        String mode = request.mode() == null ? "RUN" : request.mode().toUpperCase(Locale.ROOT);
        if (!mode.equals("RUN") && !mode.equals("TAIL")) {
            throw new SqlSyntaxException("The mode is RUN or TAIL.", request.mode());
        }
        return mode;
    }

    /**
     * Stop a running search of the caller's, on whichever replica holds it. The stop is sent and answered 202: the
     * replica running the search ends it, and its stream says so with the {@code done} event. A search that has
     * already ended, or is another caller's, ignores the stop.
     */
    @PostMapping("/queries/{queryId}/stop")
    public ResponseEntity<Void> stop(@PathVariable UUID queryId) {
        running.stopAnywhere(queryId, tickets.currentOwner());
        return ResponseEntity.accepted().build();
    }

    /**
     * Ask the broker whether one indexed message is still on its queue. The index can only say what it saw; this is
     * the operation that asks the authority, and it answers UNKNOWN rather than GONE whenever the read could not
     * settle it.
     */
    @PostMapping("/verify")
    public VerifyView verify(@RequestBody VerifyRequest request) {
        MessageVerifier.Verdict verdict = verifier.verify(
                request.clusterId(),
                request.nodeId(),
                ResourceIds.nameOf(request.subscription()),
                messageId(request.messageId()),
                request.timestamp());
        return new VerifyView(verdict.presence().name(), verdict.detail());
    }

    /** What the dialect offers, for completion and help. */
    @GetMapping("/catalogue")
    public SearchCatalogueView catalogue() {
        return SqlCatalogueViews.CATALOGUE;
    }

    /** Offers for the word being typed, from a small sample of the clusters the caller may read. */
    @PostMapping("/fields")
    public FieldsView fields(@RequestBody FieldsRequest request) {
        return mapper.toView(sampler.complete(new FieldSampler.Request(
                request.from(),
                request.clusterIds(),
                FieldSampler.Kind.valueOf(request.kind().toUpperCase(Locale.ROOT)),
                request.field(),
                request.prefix())));
    }
}
