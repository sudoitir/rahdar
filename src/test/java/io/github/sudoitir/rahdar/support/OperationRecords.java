package io.github.sudoitir.rahdar.support;

import io.github.sudoitir.rahdar.kernel.gate.Effect;
import io.github.sudoitir.rahdar.kernel.gate.GatedOperation;
import io.github.sudoitir.rahdar.kernel.security.RahdarPrincipal;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

/** What the gate recorded of the changes to a cluster, for the tests of the services that pass it. */
public final class OperationRecords {

    private OperationRecords() {}

    /** Each operation recorded on the cluster as {@code type STATE}, oldest first. */
    public static List<String> of(JdbcTemplate jdbc, UUID clusterId) {
        return jdbc.queryForList(
                "SELECT type || ' ' || state FROM operation_run WHERE cluster_id = ? ORDER BY id",
                String.class,
                clusterId);
    }

    /** What the gate shows of the change, and pins it to, as whoever is signed in. */
    @SuppressWarnings("unchecked")
    public static <P extends Record> Effect estimate(List<GatedOperation<?>> operations, P params) {
        return ((GatedOperation<P>) operationOf(operations, params)).estimate(params);
    }

    public static GatedOperation<?> operationOf(List<GatedOperation<?>> operations, Record params) {
        return operations.stream()
                .filter(o -> o.paramsType() == params.getClass())
                .findFirst()
                .orElseThrow();
    }

    /** Signs in somebody who holds nothing. */
    public static void signInWithoutGrants() {
        RahdarPrincipal nobody = new RahdarPrincipal(null, "nobody", Set.of(), false);
        SecurityContextHolder.getContext()
                .setAuthentication(
                        UsernamePasswordAuthenticationToken.authenticated(nobody, null, nobody.getAuthorities()));
    }
}
