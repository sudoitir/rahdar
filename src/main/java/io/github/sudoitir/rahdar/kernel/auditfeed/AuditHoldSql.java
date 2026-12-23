package io.github.sudoitir.rahdar.kernel.auditfeed;

import io.github.sudoitir.rahdar.kernel.audit.AuditHold;
import java.sql.Array;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.function.Function;

/** The one place that says in SQL which audit records a hold covers, whether a plugin's or a legal one. */
public final class AuditHoldSql {

    /**
     * Whether a hold covers the audit record {@code e}. A hold is one row of the unnest: a null field matches anything,
     * so a hold with no fields covers everything and no holds cover nothing. What someone did with an API token is
     * recorded as {@code name [token: label]}, and is theirs.
     */
    public static final String COVERED = """
            EXISTS (
                SELECT 1 FROM unnest(?::timestamptz[], ?::timestamptz[], ?::uuid[], ?::text[], ?::text[], ?::text[], ?::text[])
                    AS h(f, t, c, u, a, tt, tn)
                WHERE (h.f IS NULL OR e.ts >= h.f)
                  AND (h.t IS NULL OR e.ts <= h.t)
                  AND (h.c IS NULL OR e.cluster_id = h.c)
                  AND (h.u IS NULL OR e.username = h.u OR starts_with(e.username, h.u || ' [token: '))
                  AND (h.a IS NULL OR e.action = h.a)
                  AND (h.tt IS NULL OR e.target_type = h.tt)
                  AND (h.tn IS NULL OR e.target_name = h.tn))""";

    private AuditHoldSql() {}

    /**
     * Binds {@link #COVERED} from parameter {@code first} on: the holds as parallel arrays. Values are only ever bound,
     * never written into the SQL.
     *
     * @return the parameter after the last one
     */
    public static int bind(PreparedStatement ps, int first, List<AuditHold> holds) throws SQLException {
        Connection connection = ps.getConnection();
        int i = first;
        ps.setArray(i++, array(connection, "timestamptz", holds, h -> text(h.from())));
        ps.setArray(i++, array(connection, "timestamptz", holds, h -> text(h.to())));
        ps.setArray(i++, array(connection, "uuid", holds, AuditHold::clusterId));
        ps.setArray(i++, array(connection, "text", holds, AuditHold::username));
        ps.setArray(i++, array(connection, "text", holds, AuditHold::action));
        ps.setArray(i++, array(connection, "text", holds, AuditHold::targetType));
        ps.setArray(i++, array(connection, "text", holds, AuditHold::targetName));
        return i;
    }

    /**
     * In UTC, and saying so. The driver writes a {@link Timestamp} in an array in the JVM's zone without naming it, and
     * in autumn one hour of that names two times.
     */
    private static String text(Instant at) {
        return at == null ? null : at.toString();
    }

    static Timestamp timestamp(Instant at) {
        return at == null ? null : Timestamp.from(at);
    }

    private static Array array(
            Connection connection, String type, List<AuditHold> holds, Function<AuditHold, Object> field)
            throws SQLException {
        return connection.createArrayOf(type, holds.stream().map(field).toArray());
    }
}
