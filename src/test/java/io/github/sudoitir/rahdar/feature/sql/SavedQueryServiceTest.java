package io.github.sudoitir.rahdar.feature.sql;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.feature.sql.QueryMark.Range;
import io.github.sudoitir.rahdar.feature.sql.SavedQueryService.Draft;
import io.github.sudoitir.rahdar.feature.sql.SavedQueryService.Saved;
import io.github.sudoitir.rahdar.feature.sql.internal.persistence.SavedQuery;
import io.github.sudoitir.rahdar.feature.sql.internal.persistence.SavedQuery.Visibility;
import io.github.sudoitir.rahdar.feature.sql.internal.persistence.SavedQueryRepository;
import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.security.Actor;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;

class SavedQueryServiceTest {

    private static final UUID ME = UUID.randomUUID();
    private static final UUID OTHER = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-12-19T12:00:00Z");
    private static final String SHARED_TEXT = "SELECT * FROM 'orders.*' WHERE cluster = 'secret-eu'";

    private final SavedQueryRepository repository = mock(SavedQueryRepository.class);
    private final SqlQueryParser parser = mock(SqlQueryParser.class);
    private final QueryScopeResolver scopes = mock(QueryScopeResolver.class);
    private final ActorResolver actors = mock(ActorResolver.class);
    private final AuditService audit = mock(AuditService.class);
    private SavedQueryService service;

    @BeforeEach
    void setUp() {
        SqlProperties properties = new SqlProperties(
                50,
                50_000,
                2000,
                250_000,
                Duration.ofSeconds(30),
                2,
                Duration.ofSeconds(5),
                Duration.ofSeconds(1),
                4,
                3,
                1000,
                120,
                50,
                Duration.ofMinutes(30),
                Duration.ofDays(30),
                2,
                2000,
                Duration.ofSeconds(60),
                Duration.ofMinutes(15));
        service = new SavedQueryService(
                repository, properties, parser, scopes, actors, audit, Clock.fixed(NOW, ZoneOffset.UTC));
        when(actors.resolve()).thenReturn(new Actor("me", null, null, ME));
        when(repository.saveAndFlush(any(SavedQuery.class))).thenAnswer(i -> i.getArgument(0));
        when(repository.ownerNames(any())).thenReturn(List.of());
        when(scopes.resolve(any()))
                .thenReturn(
                        new QueryScopeResolver.Scope(QueryScopeResolver.Kind.ALL, List.of(), List.of(), 0, List.of()));
    }

    private static SavedQuery row(UUID owner, String name, String text, Visibility visibility) {
        return new SavedQuery(owner, name, text, visibility, NOW);
    }

    private void hideOneCluster() {
        QueryMark mark = QueryMark.error(
                "UNKNOWN_CLUSTER",
                "no such cluster",
                new Range(SHARED_TEXT.indexOf("'secret-eu'"), SHARED_TEXT.indexOf("'secret-eu'") + 11),
                List.of());
        when(parser.parse(SHARED_TEXT)).thenReturn(mock(QueryAst.class));
        when(scopes.resolve(any()))
                .thenReturn(new QueryScopeResolver.Scope(
                        QueryScopeResolver.Kind.LIST, List.of(), List.of(), 1, List.of(mark)));
    }

    @Test
    void aNonOwnerCannotChangeOrDeleteASharedQuery() {
        UUID id = UUID.randomUUID();
        when(repository.findById(id)).thenReturn(Optional.of(row(OTHER, "theirs", "q", Visibility.SHARED)));

        assertThatThrownBy(() -> service.update(id, new Draft("x", "q", "PRIVATE")))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.delete(id)).isInstanceOf(AccessDeniedException.class);
        verify(repository, never()).delete(any(SavedQuery.class));
    }

    @Test
    void anotherOperatorsPrivateQueryIsNotFound() {
        UUID id = UUID.randomUUID();
        when(repository.findById(id)).thenReturn(Optional.of(row(OTHER, "theirs", "q", Visibility.PRIVATE)));

        assertThatThrownBy(() -> service.delete(id)).isInstanceOf(NotFoundException.class);
    }

    @Test
    void aSharedQueryNamesNoClusterTheReaderCannotSeeButCountsIt() {
        hideOneCluster();
        when(repository.visibleTo(ME)).thenReturn(List.of(row(OTHER, "shared", SHARED_TEXT, Visibility.SHARED)));

        Saved saved = service.list().getFirst();

        assertThat(saved.query()).isEqualTo("SELECT * FROM 'orders.*' WHERE cluster = '(hidden cluster)'");
        assertThat(saved.query()).doesNotContain("secret-eu");
        assertThat(saved.hiddenClusters()).isEqualTo(1);
        assertThat(saved.mine()).isFalse();
    }

    @Test
    void theOwnersTextIsKeptAsTheyWroteIt() {
        hideOneCluster();
        when(repository.visibleTo(ME)).thenReturn(List.of(row(ME, "mine", SHARED_TEXT, Visibility.PRIVATE)));

        Saved saved = service.list().getFirst();

        assertThat(saved.query()).isEqualTo(SHARED_TEXT);
        assertThat(saved.hiddenClusters()).isEqualTo(1);
    }

    @Test
    void ownQueriesComeFirstThenSharedByName() {
        when(parser.parse(any())).thenThrow(new SqlSyntaxException("no", "x"));
        when(repository.visibleTo(ME))
                .thenReturn(List.of(
                        row(OTHER, "alpha", "q", Visibility.SHARED),
                        row(ME, "zeta", "q", Visibility.PRIVATE),
                        row(OTHER, "beta", "q", Visibility.SHARED)));

        assertThat(service.list()).extracting(Saved::name).containsExactly("zeta", "alpha", "beta");
    }

    @Test
    void aTakenNameIsAConflict() {
        when(repository.nameTaken(ME, "dup", null)).thenReturn(true);

        assertThatThrownBy(() -> service.create(new Draft("dup", "q", null)))
                .isInstanceOf(ConflictException.class)
                .extracting(e -> ((ConflictException) e).type())
                .isEqualTo(SqlProblems.SAVED_NAME_TAKEN);
    }

    @Test
    void anOperatorAtTheLimitCannotSaveAnother() {
        when(repository.countByOwnerId(ME)).thenReturn(2L);

        assertThatThrownBy(() -> service.create(new Draft("one more", "q", null)))
                .isInstanceOf(ConflictException.class)
                .extracting(e -> ((ConflictException) e).type())
                .isEqualTo(SqlProblems.SAVED_LIMIT);
        verify(repository, never()).saveAndFlush(any(SavedQuery.class));
    }

    @Test
    void anOwnerSavesPrivateByDefault() {
        Saved saved = service.create(new Draft("  mine  ", "SELECT 1", null));

        assertThat(saved.name()).isEqualTo("mine");
        assertThat(saved.visibility()).isEqualTo(Visibility.PRIVATE);
        assertThat(saved.mine()).isTrue();
    }

    @Test
    void runningASavedQueryUsesTheStoredTextOfTheCallersOwnOrASharedOne() {
        UUID own = UUID.randomUUID();
        UUID shared = UUID.randomUUID();
        when(repository.findById(own))
                .thenReturn(Optional.of(row(ME, "mine", "SELECT * FROM mine", Visibility.PRIVATE)));
        when(repository.findById(shared)).thenReturn(Optional.of(row(OTHER, "theirs", SHARED_TEXT, Visibility.SHARED)));

        assertThat(service.textToRun(own)).isEqualTo("SELECT * FROM mine");
        assertThat(service.textToRun(shared)).isEqualTo(SHARED_TEXT);
    }

    @Test
    void anotherOperatorsPrivateQueryCannotBeRunAndIsNotFound() {
        UUID id = UUID.randomUUID();
        when(repository.findById(id)).thenReturn(Optional.of(row(OTHER, "theirs", "q", Visibility.PRIVATE)));

        assertThatThrownBy(() -> service.textToRun(id)).isInstanceOf(NotFoundException.class);
    }

    @Test
    void aWriteIsAuditedByNameAndVisibilityNeverByItsText() {
        AuditEvent event = mock(AuditEvent.class);
        when(audit.begin(any(), any(), any(), any(), any(), any(), any(), eq(false)))
                .thenReturn(event);

        service.create(new Draft("my search", "SELECT * FROM 'orders.*'", "SHARED"));

        verify(audit)
                .begin(
                        any(),
                        eq("sql.saved.create"),
                        eq("saved-search"),
                        eq("my search"),
                        eq(null),
                        eq(null),
                        eq(java.util.Map.of("visibility", "SHARED")),
                        eq(false));
        verify(audit).succeed(event, 1);
    }
}
