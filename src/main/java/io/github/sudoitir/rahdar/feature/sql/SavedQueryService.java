package io.github.sudoitir.rahdar.feature.sql;

import io.github.sudoitir.rahdar.feature.sql.QueryMark.Range;
import io.github.sudoitir.rahdar.feature.sql.internal.persistence.SavedQuery;
import io.github.sudoitir.rahdar.feature.sql.internal.persistence.SavedQuery.Visibility;
import io.github.sudoitir.rahdar.feature.sql.internal.persistence.SavedQueryRepository;
import io.github.sudoitir.rahdar.feature.sql.internal.persistence.SavedQueryRepository.OwnerName;
import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.core.ResourceForbiddenException;
import io.github.sudoitir.rahdar.kernel.security.Actor;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Saved searches (design 1.5 of the message-search change). A private search is invisible to everyone but its owner,
 * a shared one is readable by all and changed only by its owner. A shared text that names a cluster the reader
 * cannot see shows {@value #HIDDEN} in its place and counts it, so a name is never learnt from someone else's search.
 * Running a saved search is planning its stored text under the runner's own permissions, which is the search
 * endpoints' job.
 */
@Service
@RequiredArgsConstructor
public class SavedQueryService {

    static final String HIDDEN = "'(hidden cluster)'";
    static final int MAX_NAME = 120;
    static final int MAX_QUERY = 20_000;
    private static final String TARGET = "saved-search";

    private final SavedQueryRepository repository;
    private final SqlProperties properties;
    private final SqlQueryParser parser;
    private final QueryScopeResolver scopes;
    private final ActorResolver actors;
    private final AuditService audit;
    private final Clock clock;

    /** A saved search as one reader sees it. */
    public record Saved(
            UUID id,
            String name,
            String query,
            Visibility visibility,
            UUID ownerId,
            String ownerName,
            boolean mine,
            Instant updatedAt,
            int hiddenClusters) {}

    /** What the caller asks to keep. */
    public record Draft(String name, String query, String visibility) {}

    /** The caller's own searches first, then the shared ones, each group by name. */
    @Transactional(readOnly = true)
    public List<Saved> list() {
        UUID me = caller();
        List<SavedQuery> rows = repository.visibleTo(me);
        Map<UUID, String> owners = ownerNames(rows);
        return rows.stream()
                .sorted(Comparator.comparing((SavedQuery s) -> !s.getOwnerId().equals(me))
                        .thenComparing(s -> s.getName().toLowerCase(Locale.ROOT)))
                .map(s -> view(s, me, owners))
                .toList();
    }

    /**
     * The stored text of a saved search the caller may run: their own, or a shared one. Someone else's private search
     * is not found. The text is run under the runner's own permissions, never the owner's.
     */
    @Transactional(readOnly = true)
    public String textToRun(UUID id) {
        UUID me = caller();
        SavedQuery row = repository.findById(id).orElseThrow(() -> new NotFoundException("saved search", id));
        if (!row.getOwnerId().equals(me) && row.visibility() == Visibility.PRIVATE) {
            throw new NotFoundException("saved search", id);
        }
        return row.getQuery();
    }

    @Transactional
    public Saved create(Draft draft) {
        UUID me = caller();
        Draft checked = validate(draft);
        if (repository.countByOwnerId(me) >= properties.maxSavedPerUser()) {
            throw new ConflictException(
                    SqlProblems.SAVED_LIMIT,
                    "You already keep " + properties.maxSavedPerUser() + " saved searches. Delete one first.");
        }
        requireFreeName(me, checked.name(), null);
        SavedQuery row = new SavedQuery(
                me, checked.name(), checked.query(), Visibility.valueOf(checked.visibility()), clock.instant());
        return audited("sql.saved.create", checked, () -> saveAndView(row, me));
    }

    @Transactional
    public Saved update(UUID id, Draft draft) {
        UUID me = caller();
        SavedQuery row = ownedBy(id, me);
        Draft checked = validate(draft);
        requireFreeName(me, checked.name(), id);
        return audited("sql.saved.update", checked, () -> {
            row.setName(checked.name());
            row.setQuery(checked.query());
            row.setVisibility(checked.visibility());
            row.setUpdatedAt(clock.instant());
            return saveAndView(row, me);
        });
    }

    @Transactional
    public void delete(UUID id) {
        SavedQuery row = ownedBy(id, caller());
        audited("sql.saved.delete", new Draft(row.getName(), null, row.getVisibility()), () -> {
            repository.delete(row);
            return null;
        });
    }

    /**
     * Records a write before it is made and its outcome after (ADR-0078). The text of the search is not recorded, only
     * its name and who may read it: the text can hold values the audit trail should not keep.
     */
    private <T> T audited(String action, Draft draft, Supplier<T> write) {
        AuditEvent event = audit.begin(
                actors.resolve(),
                action,
                TARGET,
                draft.name(),
                null,
                null,
                Map.of("visibility", draft.visibility()),
                false);
        try {
            T result = write.get();
            audit.succeed(event, 1);
            return result;
        } catch (RuntimeException e) {
            audit.fail(event, e.getMessage());
            throw e;
        }
    }

    /** The row if the caller owns it; a private one of someone else's is not found, a shared one is forbidden. */
    private SavedQuery ownedBy(UUID id, UUID me) {
        SavedQuery row = repository.findById(id).orElseThrow(() -> new NotFoundException("saved search", id));
        if (row.getOwnerId().equals(me)) {
            return row;
        }
        if (row.visibility() == Visibility.PRIVATE) {
            throw new NotFoundException("saved search", id);
        }
        throw new ResourceForbiddenException(
                "owner", "saved search", row.getName(), "Only the owner of a saved search can change or delete it.");
    }

    private void requireFreeName(UUID owner, String name, UUID excluding) {
        if (repository.nameTaken(owner, name, excluding)) {
            throw nameTaken(name);
        }
    }

    private static ConflictException nameTaken(String name) {
        return new ConflictException(
                SqlProblems.SAVED_NAME_TAKEN, "You already have a saved search named '" + name + "'.");
    }

    private Saved saveAndView(SavedQuery row, UUID me) {
        try {
            SavedQuery saved = repository.saveAndFlush(row);
            return view(saved, me, ownerNames(List.of(saved)));
        } catch (DataIntegrityViolationException e) {
            // Two requests with the same name raced past the check; the unique index decided.
            throw new ConflictException(
                    SqlProblems.SAVED_NAME_TAKEN, nameTaken(row.getName()).getMessage(), e);
        }
    }

    private static Draft validate(Draft draft) {
        String name = draft.name() == null ? "" : draft.name().strip();
        if (name.isEmpty() || name.length() > MAX_NAME) {
            throw new IllegalArgumentException("A saved search's name is 1 to " + MAX_NAME + " characters.");
        }
        if (draft.query() == null || draft.query().isBlank() || draft.query().length() > MAX_QUERY) {
            throw new IllegalArgumentException("A saved search's text is 1 to " + MAX_QUERY + " characters.");
        }
        String visibility =
                draft.visibility() == null ? "PRIVATE" : draft.visibility().toUpperCase(Locale.ROOT);
        if (!Set.of("PRIVATE", "SHARED").contains(visibility)) {
            throw new IllegalArgumentException("Visibility is PRIVATE or SHARED.");
        }
        return new Draft(name, draft.query(), visibility);
    }

    private Map<UUID, String> ownerNames(List<SavedQuery> rows) {
        Set<UUID> ids = rows.stream().map(SavedQuery::getOwnerId).collect(Collectors.toSet());
        Map<UUID, String> names = new HashMap<>();
        if (!ids.isEmpty()) {
            for (OwnerName owner : repository.ownerNames(ids)) {
                names.put(owner.getId(), owner.getUsername());
            }
        }
        return names;
    }

    private Saved view(SavedQuery row, UUID me, Map<UUID, String> owners) {
        boolean mine = row.getOwnerId().equals(me);
        String query = row.getQuery();
        int hidden = 0;
        try {
            QueryScopeResolver.Scope scope = scopes.resolve(parser.parse(query));
            hidden = scope.hiddenNamed();
            if (!mine) {
                query = hide(query, scope.marks());
            }
        } catch (SqlSyntaxException _) {
            // A text that no longer parses names no cluster the reader could be told about.
        }
        return new Saved(
                row.getId(),
                row.getName(),
                query,
                row.visibility(),
                row.getOwnerId(),
                owners.getOrDefault(row.getOwnerId(), ""),
                mine,
                row.getUpdatedAt(),
                hidden);
    }

    /** Replaces each literal the reader cannot see, from the end so the earlier places stay true. */
    private static String hide(String query, List<QueryMark> marks) {
        StringBuilder text = new StringBuilder(query);
        marks.stream()
                .filter(m -> QueryScopeResolver.UNKNOWN_CLUSTER.equals(m.code()))
                .map(QueryMark::range)
                .sorted(Comparator.comparingInt(Range::from).reversed())
                .forEach(range -> text.replace(range.from(), range.to(), HIDDEN));
        return text.toString();
    }

    private UUID caller() {
        Actor actor = actors.resolve();
        if (actor.userId() == null) {
            throw new ResourceForbiddenException(
                    "sign-in", "saved search", "own", "Saved searches belong to a signed-in user.");
        }
        return actor.userId();
    }
}
