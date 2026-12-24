package io.github.sudoitir.rahdar.feature.boards;

import io.github.sudoitir.rahdar.feature.boards.Board.Draft;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.core.PagedView;
import io.github.sudoitir.rahdar.kernel.core.ResourceQuery;
import io.github.sudoitir.rahdar.kernel.security.TeamRef;
import io.github.sudoitir.rahdar.kernel.views.SavedView.Audience;
import io.github.sudoitir.rahdar.kernel.views.Sharing;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.cfg.EnumFeature;
import tools.jackson.databind.json.JsonMapper;

/** Boards, shared by the rules of {@link Sharing}. */
@Service
public class BoardService {

    static final int MAX_PER_USER = 100;
    static final int MAX_PANELS = 40;
    /** Of the panels as they are stored: every board of a list is read whole. */
    static final int MAX_STORED = 32_000;

    private static final int MAX_TEXT = 200;
    private static final int MAX_CLUSTERS = 200;
    private static final int MAX_TOP = 20;
    private static final Pattern RANGE = Pattern.compile("[0-9]{1,4}[a-z]{1,3}");
    private static final Pattern ID = Pattern.compile("[A-Za-z0-9-]{1,40}");
    private static final TypeReference<List<Panel>> PANELS = new TypeReference<>() {};
    private static final String THING = "board";
    private static final String THINGS = "boards";

    private static final String SELECT = """
            SELECT b.id, b.name, b.time_range, b.panels::text AS panels, b.everyone, b.team_id, t.name AS team_name,
                   b.owner_id, u.username, b.updated_at
              FROM board b
              JOIN app_user u ON u.id = b.owner_id
              LEFT JOIN team t ON t.id = b.team_id
            """;

    private static final String MAY_OPEN = " WHERE b.owner_id = :me OR b.everyone OR b.team_id = ANY(:teams)";

    private final JdbcClient jdbc;
    private final JsonMapper json;
    /** Reads what a newer release stored: a value that is not known here is one panel's, never the whole list's. */
    private final JsonMapper stored;

    private final Sharing sharing;

    BoardService(JdbcClient jdbc, JsonMapper json, Sharing sharing) {
        this.jdbc = jdbc;
        this.json = json;
        this.stored = json.rebuild()
                .enable(
                        EnumFeature.READ_UNKNOWN_ENUM_VALUES_USING_DEFAULT_VALUE,
                        EnumFeature.READ_UNKNOWN_ENUM_VALUES_AS_NULL)
                .build();
        this.sharing = sharing;
    }

    /** The boards the caller may open, their own first, then by name. */
    @Transactional(readOnly = true)
    public PagedView<Board> list(ResourceQuery page) {
        UUID me = sharing.caller(THINGS);
        UUID[] teams = sharing.teamsOf(me);
        long count = jdbc.sql("SELECT count(*) FROM board b" + MAY_OPEN)
                .param("me", me)
                .param("teams", teams)
                .query(Long.class)
                .single();
        List<Board> boards = jdbc.sql(SELECT + MAY_OPEN + """
                 ORDER BY b.owner_id <> :me, lower(b.name), b.id
                 LIMIT :limit OFFSET :offset
                """)
                .param("me", me)
                .param("teams", teams)
                .param("limit", page.size())
                .param("offset", page.offset())
                .query((row, _) -> board(row, me))
                .list();
        return new PagedView<>(boards, page.page(), page.size(), count, page.offset() + boards.size() < count);
    }

    @Transactional(readOnly = true)
    public Board get(UUID id) {
        UUID me = sharing.caller(THINGS);
        Board board = find(id, me);
        if (!board.mine() && !sharing.opens(me, board.audience(), teamOf(board))) {
            throw new NotFoundException(THING, id);
        }
        return board;
    }

    @Transactional
    public Board create(Draft draft) {
        UUID me = sharing.caller(THINGS);
        Draft checked = validate(draft, me, null);
        // One at a time for each owner, or two at once would both find room for the last one.
        jdbc.sql("SELECT id FROM app_user WHERE id = :me FOR NO KEY UPDATE")
                .param("me", me)
                .query(UUID.class)
                .single();
        long kept = jdbc.sql("SELECT count(*) FROM board WHERE owner_id = :me")
                .param("me", me)
                .query(Long.class)
                .single();
        if (kept >= MAX_PER_USER) {
            throw new ConflictException(
                    BoardsProblems.TOO_MANY, "You already keep " + MAX_PER_USER + " boards. Delete one first.");
        }
        return audited("board.create", checked, () -> find(write(checked, """
                INSERT INTO board (name, time_range, panels, owner_id, team_id, everyone)
                VALUES (:name, :range, :panels::jsonb, :me, :team, :everyone)
                RETURNING id
                """, me, null, null), me));
    }

    /** @param seen when the board the change is made to was last changed, or null to write over whatever is there */
    @Transactional
    public Board update(UUID id, Draft draft, Instant seen) {
        UUID me = sharing.caller(THINGS);
        Draft checked = validate(draft, me, owned(id, me));
        return audited("board.update", checked, () -> find(write(checked, """
                UPDATE board
                   SET name = :name, time_range = :range, panels = :panels::jsonb, team_id = :team,
                       everyone = :everyone, updated_at = now()
                 WHERE owner_id = :me AND id = :id
                   AND (CAST(:seen AS timestamptz) IS NULL OR updated_at = CAST(:seen AS timestamptz))
                RETURNING id
                """, me, id, seen), me));
    }

    @Transactional
    public void delete(UUID id) {
        UUID me = sharing.caller(THINGS);
        Board board = owned(id, me);
        audited(
                "board.delete",
                new Draft(board.name(), board.range(), board.panels(), board.audience(), null),
                () -> jdbc.sql("DELETE FROM board WHERE id = :id AND owner_id = :me")
                        .param("id", id)
                        .param("me", me)
                        .update());
    }

    private UUID write(Draft draft, String sql, UUID me, UUID id, Instant seen) {
        try {
            return jdbc.sql(sql)
                    .param("name", draft.name())
                    .param("range", draft.range())
                    .param("panels", textOf(draft.panels()))
                    .param("seen", seen == null ? null : seen.atOffset(ZoneOffset.UTC))
                    .param("me", me)
                    .param("id", id)
                    .param("team", draft.teamId())
                    .param("everyone", draft.audience() == Audience.EVERYONE)
                    .query(UUID.class)
                    .optional()
                    .orElseThrow(() -> new ConflictException(
                            BoardsProblems.CHANGED,
                            "The board '" + draft.name() + "' was changed or deleted after you opened it."));
        } catch (DuplicateKeyException e) {
            throw new ConflictException(
                    BoardsProblems.NAME_TAKEN, "You already have a board named '" + draft.name() + "'.", e);
        }
    }

    private String textOf(List<Panel> panels) {
        String text = json.writeValueAsString(panels);
        require(
                text.length() <= MAX_STORED,
                "The board's panels hold too much. Take some out, or name fewer clusters.");
        return text;
    }

    private Board find(UUID id, UUID me) {
        return jdbc.sql(SELECT + " WHERE b.id = :id")
                .param("id", id)
                .query((row, _) -> board(row, me))
                .optional()
                .orElseThrow(() -> new NotFoundException(THING, id));
    }

    private Board owned(UUID id, UUID me) {
        Board board = find(id, me);
        if (!board.mine()) {
            throw sharing.notOwned(THING, id, board.name(), sharing.opens(me, board.audience(), teamOf(board)));
        }
        return board;
    }

    private static UUID teamOf(Board board) {
        return board.team() == null ? null : board.team().id();
    }

    private Draft validate(Draft draft, UUID me, Board before) {
        String name = Sharing.checkedName(THING, draft.name());
        if (draft.range() == null || !RANGE.matcher(draft.range()).matches()) {
            throw new IllegalArgumentException("The range is a length of time such as 24h.");
        }
        List<Panel> panels = draft.panels() == null ? List.of() : draft.panels();
        if (panels.size() > MAX_PANELS) {
            throw new IllegalArgumentException("A board holds at most " + MAX_PANELS + " panels.");
        }
        Set<String> ids = new HashSet<>();
        for (Panel panel : panels) {
            check(panel);
            if (!ids.add(panel.id())) {
                throw new IllegalArgumentException("Two panels have the id '" + panel.id() + "'.");
            }
        }
        Audience audience = sharing.checkedAudience(
                THING, me, draft.audience(), draft.teamId(), before == null ? null : teamOf(before));
        return new Draft(name, draft.range(), panels, audience, draft.teamId());
    }

    private static void check(Panel panel) {
        require(panel != null && panel.id() != null && ID.matcher(panel.id()).matches(), "A panel needs an id.");
        require(
                panel.kind() != null && panel.kind() != Panel.PanelKind.UNKNOWN,
                "The panel '" + panel.id() + "' is of no kind that is known here.");
        require(panel.width() >= 1 && panel.width() <= 4, "A panel's width is 1 to 4.");
        require(
                panel.kind() == Panel.PanelKind.ALERTS
                        || (panel.metric() != null && !panel.metric().isBlank()),
                "A panel needs a metric.");
        require(
                switch (panel.kind()) {
                    case CHART -> panel.splitBy() != null;
                    case TOP -> panel.splitBy() != null && panel.splitBy() != Panel.PanelSplit.TOTAL;
                    default -> true;
                },
                "A chart and a top list say what gets a line or a row of its own.");
        require(
                isText(panel.title()) && isText(panel.metric()) && isText(panel.name()),
                "A panel's words are at most " + MAX_TEXT + " characters.");
        require(
                panel.clusters() == null
                        || (panel.clusters().size() <= MAX_CLUSTERS
                                && !panel.clusters().contains(null)),
                "A panel names at most " + MAX_CLUSTERS + " clusters.");
        require(
                panel.top() == null || (panel.top() >= 1 && panel.top() <= MAX_TOP),
                "A panel draws 1 to " + MAX_TOP + " series.");
        require(isNumber(panel.warnAt()) && isNumber(panel.criticalAt()), "A threshold is a number.");
    }

    /** PostgreSQL's jsonb cannot hold the NUL character. */
    private static boolean isText(String text) {
        return text == null || (text.length() <= MAX_TEXT && text.indexOf('\0') < 0);
    }

    private static boolean isNumber(Double value) {
        return value == null || Double.isFinite(value);
    }

    private static void require(boolean holds, String otherwise) {
        if (!holds) {
            throw new IllegalArgumentException(otherwise);
        }
    }

    private <T> T audited(String action, Draft draft, Supplier<T> write) {
        return sharing.audited(
                action,
                THING,
                draft.name(),
                Map.of(
                        "audience",
                        draft.audience().name(),
                        "panels",
                        draft.panels().size()),
                write);
    }

    private Board board(ResultSet row, UUID me) throws SQLException {
        UUID team = row.getObject("team_id", UUID.class);
        return new Board(
                row.getObject("id", UUID.class),
                row.getString("name"),
                row.getString("time_range"),
                stored.readValue(row.getString("panels"), PANELS),
                Sharing.audienceOf(row.getBoolean("everyone"), team),
                team == null ? null : new TeamRef(team, row.getString("team_name")),
                row.getString("username"),
                row.getObject("owner_id", UUID.class).equals(me),
                row.getObject("updated_at", OffsetDateTime.class).toInstant());
    }
}
