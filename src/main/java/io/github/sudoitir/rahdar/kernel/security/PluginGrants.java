package io.github.sudoitir.rahdar.kernel.security;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Who was given a permission of a plugin by its name, for what is said before the plugin goes. */
@Component
@RequiredArgsConstructor
public class PluginGrants {

    /** @param token whether it is an API token; a role otherwise */
    public record Holder(String name, boolean token, List<String> permissions) {}

    private final JdbcClient jdbc;
    private final ObjectProvider<TokenGrantHolders> tokens;

    /** Roles first. One that holds everything loses nothing and is not among them. */
    public List<Holder> ofPlugin(String pluginId) {
        String prefix = pluginId + ":";
        List<Holder> roles = jdbc.sql("""
                        SELECT r.name, array_agg(p.action ORDER BY p.action) AS actions
                        FROM role r JOIN role_permission p ON p.role_id = r.id
                        WHERE starts_with(p.action, ?) GROUP BY r.id, r.name ORDER BY r.name, r.id""")
                .param(prefix)
                .query((rs, _) -> new Holder(
                        rs.getString("name"),
                        false,
                        Arrays.asList((String[]) rs.getArray("actions").getArray())))
                .list();
        return Stream.concat(
                        roles.stream(), tokens.stream().flatMap(source -> source.withPrefix(prefix).stream()))
                .toList();
    }
}
