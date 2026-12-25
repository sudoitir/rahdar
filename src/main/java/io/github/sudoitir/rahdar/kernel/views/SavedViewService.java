package io.github.sudoitir.rahdar.kernel.views;

import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.security.TeamRef;
import io.github.sudoitir.rahdar.kernel.views.SavedView.Audience;
import io.github.sudoitir.rahdar.kernel.views.SavedView.Draft;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Saved views. A private one is invisible to everyone but its owner, one shared with a team to everyone outside it; only
 * the owner changes a view. Who is in a team is asked at every read, so leaving it ends the access. A view of a team that
 * is deleted goes back to its owner alone.
 */
@Service
@RequiredArgsConstructor
public class SavedViewService {

    static final int MAX_PER_USER = 200;
    static final int MAX_LISTED = 1_000;
    static final int MAX_JSON = 16_000;
    private static final Pattern PAGE = Pattern.compile("(cluster|estate)/[A-Za-z0-9._/-]{0,190}");
    private static final TypeReference<Map<String, Object>> VALUES = new TypeReference<>() {};
    private static final String TARGET = "saved-view";

    private static final String SELECT = """
            SELECT v.id, v.name, v.page, v.search::text AS search, v.tables::text AS tables, v.everyone, v.team_id,
                   t.name AS team_name, v.owner_id, u.username, v.updated_at
              FROM saved_view v
              JOIN app_user u ON u.id = v.owner_id
              LEFT JOIN team t ON t.id = v.team_id
            """;

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final Sharing sharing;

    /** Every view the caller may open, their own first, then by name. */
    @Transactional(readOnly = true)
    public List<SavedView> list() {
        UUID me = sharing.caller("saved views");
        return jdbc.sql(SELECT + """
                 WHERE v.owner_id = :me OR v.everyone OR v.team_id = ANY(:teams)
                 ORDER BY v.owner_id <> :me, lower(v.name), v.id
                 LIMIT :limit
                """)
                .param("me", me)
                .param("teams", sharing.teamsOf(me))
                .param("limit", MAX_LISTED)
                .query((row, _) -> view(row, me))
                .list();
    }

    @Transactional
    public SavedView create(Draft draft) {
        UUID me = sharing.caller("saved views");
        Draft checked = validate(draft, me, null);
        long kept = jdbc.sql("SELECT count(*) FROM saved_view WHERE owner_id = :me")
                .param("me", me)
                .query(Long.class)
                .single();
        if (kept >= MAX_PER_USER) {
            throw new ConflictException(
                    ViewsProblems.TOO_MANY, "You already keep " + MAX_PER_USER + " saved views. Delete one first.");
        }
        return audited("view.create", checked, () -> {
            UUID id = write(checked, """
                    INSERT INTO saved_view (name, page, search, tables, owner_id, team_id, everyone)
                    VALUES (:name, :page, :search::jsonb, :tables::jsonb, :me, :team, :everyone)
                    RETURNING id
                    """, me, null);
            return find(id, me);
        });
    }

    @Transactional
    public SavedView update(UUID id, Draft draft) {
        UUID me = sharing.caller("saved views");
        SavedView before = owned(id, me);
        Draft checked = validate(draft, me, before);
        return audited("view.update", checked, () -> {
            write(checked, """
                    UPDATE saved_view
                       SET name = :name, page = :page, search = :search::jsonb, tables = :tables::jsonb,
                           team_id = :team, everyone = :everyone, updated_at = now()
                     WHERE owner_id = :me AND id = :id
                    RETURNING id
                    """, me, id);
            return find(id, me);
        });
    }

    @Transactional
    public void delete(UUID id) {
        UUID me = sharing.caller("saved views");
        SavedView view = owned(id, me);
        Draft gone = new Draft(view.name(), view.page(), Map.of(), Map.of(), view.audience(), null);
        audited(
                "view.delete",
                gone,
                () -> jdbc.sql("DELETE FROM saved_view WHERE id = :id AND owner_id = :me")
                        .param("id", id)
                        .param("me", me)
                        .update());
    }

    private UUID write(Draft draft, String sql, UUID me, UUID id) {
        try {
            return jdbc.sql(sql)
                    .param("name", draft.name())
                    .param("page", draft.page())
                    .param("search", json.writeValueAsString(draft.search()))
                    .param("tables", json.writeValueAsString(draft.tables()))
                    .param("me", me)
                    .param("id", id)
                    .param("team", draft.teamId())
                    .param("everyone", draft.audience() == Audience.EVERYONE)
                    .query(UUID.class)
                    .optional()
                    .orElseThrow(() -> new NotFoundException("saved view", id));
        } catch (DuplicateKeyException e) {
            throw new ConflictException(
                    ViewsProblems.NAME_TAKEN, "You already have a view named '" + draft.name() + "' on this page.", e);
        }
    }

    private SavedView find(UUID id, UUID me) {
        return jdbc.sql(SELECT + " WHERE v.id = :id")
                .param("id", id)
                .query((row, _) -> view(row, me))
                .optional()
                .orElseThrow(() -> new NotFoundException("saved view", id));
    }

    /** The view if the caller owns it. One they may open is refused; one they may not is not found. */
    private SavedView owned(UUID id, UUID me) {
        SavedView view = find(id, me);
        if (view.mine()) {
            return view;
        }
        UUID team = view.team() == null ? null : view.team().id();
        throw sharing.notOwned("saved view", id, view.name(), sharing.opens(me, view.audience(), team));
    }

    private Draft validate(Draft draft, UUID me, SavedView before) {
        String name = Sharing.checkedName("view", draft.name());
        if (draft.page() == null || !PAGE.matcher(draft.page()).matches()) {
            throw new IllegalArgumentException("The page is 'cluster/' or 'estate/' and the path of a page.");
        }
        Map<String, Object> search = draft.search() == null ? Map.of() : draft.search();
        Map<String, Object> tables = draft.tables() == null ? Map.of() : draft.tables();
        checkSize(search);
        checkSize(tables);
        UUID sharedWith =
                before == null || before.team() == null ? null : before.team().id();
        Audience audience = sharing.checkedAudience("view", me, draft.audience(), draft.teamId(), sharedWith);
        return new Draft(name, draft.page(), search, tables, audience, draft.teamId());
    }

    private void checkSize(Map<String, Object> values) {
        String text = json.writeValueAsString(values);
        // PostgreSQL's jsonb cannot hold the NUL character.
        if (text.length() > MAX_JSON || text.contains("\\u0000")) {
            throw new IllegalArgumentException("What the view keeps is too long or not text.");
        }
    }

    /** A filter's text is not recorded. */
    private <T> T audited(String action, Draft draft, Supplier<T> write) {
        return sharing.audited(
                action,
                TARGET,
                draft.name(),
                Map.of("page", draft.page(), "audience", draft.audience().name()),
                write);
    }

    private SavedView view(ResultSet row, UUID me) throws SQLException {
        UUID owner = row.getObject("owner_id", UUID.class);
        UUID team = row.getObject("team_id", UUID.class);
        Audience audience = Sharing.audienceOf(row.getBoolean("everyone"), team);
        return new SavedView(
                row.getObject("id", UUID.class),
                row.getString("name"),
                row.getString("page"),
                json.readValue(row.getString("search"), VALUES),
                json.readValue(row.getString("tables"), VALUES),
                audience,
                team == null ? null : new TeamRef(team, row.getString("team_name")),
                owner,
                row.getString("username"),
                owner.equals(me),
                row.getObject("updated_at", OffsetDateTime.class).toInstant());
    }
}
