package io.github.sudoitir.rahdar.architecture;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The rules a changeset after the baseline follows so the previous release keeps running against
 * the schema it leaves (ADR-0254): expand, then contract. {@link #lint(String)} reads one SQL
 * changeset file and returns one message per violation; an empty list is a clean file.
 *
 * <p>A change that removes or reshapes something the previous release still reads (a dropped or
 * renamed column or table, a retyped column) carries a {@code -- contract: <release>} line naming the
 * release in which no running code uses it any more.
 */
final class ChangesetLint {

    private static final Pattern HEADER =
            Pattern.compile("^--changeset[ \\t]++(\\S++)([^\\r\\n]*+)$", Pattern.MULTILINE);
    private static final Pattern CONTRACT = Pattern.compile("^\\s*--\\s*contract:\\s*\\S+", Pattern.MULTILINE);
    private static final Pattern ROLLBACK = Pattern.compile("^\\s*--\\s*rollback\\b", Pattern.MULTILINE);
    private static final Pattern CREATE_INDEX = Pattern.compile(
            "create\\s+(?:unique\\s+)?index\\s+(?!concurrently)(?:if\\s+not\\s+exists\\s+)?\\S+\\s+on\\s+(?:only\\s+)?\"?(\\w+)");
    private static final Pattern CONCURRENTLY = Pattern.compile("\\bconcurrently\\b");
    private static final Pattern ALTER_TABLE =
            Pattern.compile("alter\\s+table\\s+(?:if\\s+exists\\s+)?(?:only\\s+)?\"?(\\w+)");
    private static final Pattern ADD_COLUMN =
            Pattern.compile("add\\s+column\\s+(?:if\\s+not\\s+exists\\s+)?(\\w+)(.*)");
    private static final Pattern SET_NOT_NULL =
            Pattern.compile("alter\\s+column\\s+\"?(\\w+)\"?\\s+set\\s+not\\s+null");
    private static final Pattern CONTRACTING =
            Pattern.compile("drop\\s+column\\b|drop\\s+table\\b|\\brename\\s+(?:to|column|constraint)\\b"
                    + "|alter\\s+column\\s+\\S+\\s+(?:set\\s+data\\s+)?type\\b");

    private ChangesetLint() {}

    /** The violations in {@code sql}, each naming its changeset; empty when the file is clean. */
    static List<String> lint(String sql) {
        List<String> found = new ArrayList<>();
        List<String> earlier = new ArrayList<>();
        Matcher header = HEADER.matcher(sql);
        List<int[]> spans = new ArrayList<>();
        List<String> ids = new ArrayList<>();
        List<String> options = new ArrayList<>();
        while (header.find()) {
            spans.add(new int[] {header.start(), header.end()});
            ids.add(header.group(1));
            options.add(header.group(2));
        }
        for (int i = 0; i < spans.size(); i++) {
            int end = i + 1 < spans.size() ? spans.get(i + 1)[0] : sql.length();
            String raw = sql.substring(spans.get(i)[1], end);
            lintChangeset(ids.get(i), options.get(i), raw, earlier, found);
            earlier.add(withoutComments(raw).toLowerCase(Locale.ROOT));
        }
        return found;
    }

    private static void lintChangeset(String id, String options, String raw, List<String> earlier, List<String> found) {
        String body = withoutComments(raw).toLowerCase(Locale.ROOT);
        if (!ROLLBACK.matcher(raw).find()) {
            found.add(id + ": has no --rollback");
        }
        if (CONCURRENTLY.matcher(body).find() && !options.replaceAll("\\s", "").contains("runInTransaction:false")) {
            found.add(id + ": uses CONCURRENTLY without runInTransaction:false on its --changeset line");
        }
        Matcher index = CREATE_INDEX.matcher(body);
        while (index.find()) {
            if (!createsTable(body, index.group(1))) {
                found.add(id + ": CREATE INDEX on " + index.group(1) + " without CONCURRENTLY");
            }
        }
        for (String statement : body.split(";")) {
            lintStatement(id, statement.strip(), body, earlier, found);
        }
        if (CONTRACTING.matcher(body).find() && !CONTRACT.matcher(raw).find()) {
            found.add(id + ": drops, renames or retypes without a '-- contract: <release>' line");
        }
    }

    private static void lintStatement(
            String id, String statement, String body, List<String> earlier, List<String> found) {
        Matcher alter = ALTER_TABLE.matcher(statement);
        if (!alter.find()) {
            return;
        }
        String table = alter.group(1);
        boolean constraint = statement.contains("add constraint")
                && (statement.contains("foreign key")
                        || Pattern.compile("\\bcheck\\s*\\(").matcher(statement).find());
        if (constraint && !statement.contains("not valid") && !createsTable(body, table)) {
            found.add(id + ": adds a FOREIGN KEY or CHECK on " + table + " without NOT VALID");
        }
        boolean keyed = statement.contains("add constraint")
                && Pattern.compile("\\b(?:unique|primary\\s+key)\\b")
                        .matcher(statement)
                        .find();
        if (keyed && !statement.contains("using index") && !createsTable(body, table)) {
            found.add(id + ": adds a UNIQUE or PRIMARY KEY on " + table
                    + " without USING INDEX (build the index CONCURRENTLY first)");
        }
        Matcher notNull = SET_NOT_NULL.matcher(statement);
        while (notNull.find()) {
            if (!provenNotNull(table, notNull.group(1), earlier)) {
                found.add(id + ": SET NOT NULL on " + table + "." + notNull.group(1)
                        + " without an earlier validated CHECK (" + notNull.group(1) + " IS NOT NULL)");
            }
        }
        for (String part : splitTopLevel(statement)) {
            Matcher column = ADD_COLUMN.matcher(part.strip());
            if (column.find()
                    && column.group(2).contains("not null")
                    && !column.group(2).contains("default")
                    && !column.group(2).contains("generated")) {
                found.add(id + ": ADD COLUMN " + table + "." + column.group(1) + " NOT NULL without DEFAULT");
            }
        }
    }

    private static boolean createsTable(String body, String table) {
        return Pattern.compile("create\\s+(?:unlogged\\s+)?table\\s+(?:if\\s+not\\s+exists\\s+)?\"?"
                        + Pattern.quote(table) + "\\b")
                .matcher(body)
                .find();
    }

    /** An earlier changeset of the file added {@code CHECK (column IS NOT NULL)} and one validated a constraint. */
    private static boolean provenNotNull(String table, String column, List<String> earlier) {
        Pattern check =
                Pattern.compile("check\\s*\\(\\s*\"?" + Pattern.quote(column) + "\"?\\s+is\\s+not\\s+null\\s*\\)");
        boolean added = earlier.stream().anyMatch(c -> check.matcher(c).find() && c.contains(table));
        boolean validated = earlier.stream().anyMatch(c -> c.contains("validate constraint"));
        return added && validated;
    }

    /** Splits at commas outside parentheses, so {@code numeric(10,2)} stays whole. */
    private static List<String> splitTopLevel(String statement) {
        List<String> parts = new ArrayList<>();
        int depth = 0;
        int start = 0;
        for (int i = 0; i < statement.length(); i++) {
            char c = statement.charAt(i);
            if (c == '(') {
                depth++;
            } else if (c == ')') {
                depth--;
            } else if (c == ',' && depth == 0) {
                parts.add(statement.substring(start, i));
                start = i + 1;
            }
        }
        parts.add(statement.substring(start));
        return parts;
    }

    /** The SQL with {@code --} comments removed, leaving string literals as they are. */
    static String withoutComments(String sql) {
        StringBuilder out = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < sql.length(); i++) {
            char c = sql.charAt(i);
            if (c == '\'') {
                quoted = !quoted;
            }
            if (!quoted && c == '-' && i + 1 < sql.length() && sql.charAt(i + 1) == '-') {
                while (i < sql.length() && sql.charAt(i) != '\n') {
                    i++;
                }
                out.append('\n');
                continue;
            }
            out.append(c);
        }
        return out.toString();
    }
}
