package io.github.sudoitir.rahdar.feature.apitokens.internal;

import io.github.sudoitir.rahdar.kernel.security.PluginGrants.Holder;
import io.github.sudoitir.rahdar.kernel.security.TokenGrantHolders;
import java.util.Arrays;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class TokenGrantHoldersAdapter implements TokenGrantHolders {

    private final JdbcTemplate jdbc;

    @Override
    public List<Holder> withPrefix(String prefix) {
        return jdbc.query(
                """
                SELECT t.name, array_agg(DISTINCT g.action ORDER BY g.action) AS actions
                FROM api_token t JOIN api_token_grant g ON g.token_id = t.id
                WHERE t.revoked_at IS NULL AND t.expires_at > now() AND starts_with(g.action, ?)
                GROUP BY t.id, t.name ORDER BY t.name, t.id""",
                (rs, _) -> new Holder(
                        rs.getString("name"),
                        true,
                        Arrays.asList((String[]) rs.getArray("actions").getArray())),
                prefix);
    }
}
