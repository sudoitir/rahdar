package io.github.sudoitir.rahdar.support;

import io.github.sudoitir.rahdar.kernel.security.Grant;
import io.github.sudoitir.rahdar.kernel.security.RahdarPrincipal;
import io.github.sudoitir.rahdar.kernel.security.ScopeIds;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

/** A signed-in user of its own for a test of gated changes, and what the real gate recorded of them. */
public final class GateProbe {

    private final JdbcTemplate jdbc;
    private final UUID user = UUID.randomUUID();

    public GateProbe(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Signs this user in with exactly these permissions, everywhere. */
    public void signIn(String... permissions) {
        RahdarPrincipal principal = new RahdarPrincipal(
                user,
                "gate-probe",
                Set.of(new Grant(Grant.ScopeType.GLOBAL, ScopeIds.GLOBAL, Set.of(permissions))),
                false);
        SecurityContextHolder.getContext()
                .setAuthentication(
                        UsernamePasswordAuthenticationToken.authenticated(principal, null, principal.getAuthorities()));
    }

    /** Each operation this user made, oldest first, as {@code type STATE}. */
    public List<String> recorded() {
        return jdbc.queryForList(
                "SELECT type || ' ' || state FROM operation_run WHERE user_id = ? ORDER BY id", String.class, user);
    }
}
