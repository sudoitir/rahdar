package io.github.sudoitir.rahdar.feature.auditexport;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.kernel.audit.AuditSwitch;
import io.github.sudoitir.rahdar.kernel.audit.AuditSwitch.AuditEffect;
import io.github.sudoitir.rahdar.kernel.audit.AuditSwitch.Taking;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditReceiverFixtures;
import io.github.sudoitir.rahdar.kernel.plugin.internal.host.PluginHost;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

/** The holds of a plugin are kept by the audit trail itself, so an installation without the audit export keeps them too. */
@TestPropertySource(properties = "rahdar.features.auditexport.enabled=false")
class HoldsWithoutAuditExportTest extends PostgresIntegrationTest {

    private static final String PLUGIN = "acme-audit-holder";

    @Autowired
    ObjectProvider<AuditSwitch> switches;

    @Autowired
    PluginHost host;

    @Autowired
    JdbcTemplate jdbc;

    @AfterEach
    void remove() {
        jdbc.execute("TRUNCATE audit_legal_hold_release, audit_legal_hold");
        AuditReceiverFixtures.removeHolder(jdbc, PLUGIN);
    }

    @Test
    void uninstallingKeepsWhatThePluginMayHold() {
        jdbc.execute("TRUNCATE audit_legal_hold_release, audit_legal_hold");
        AuditReceiverFixtures.installHolder(jdbc, PLUGIN);
        jdbc.update("UPDATE rahdar_replica SET state = 'stopped', stopped_at = now()"
                + " WHERE NOT ('audit-hand-over' = ANY (capabilities))");
        AuditSwitch audits = switches.getIfAvailable();
        assertThat(audits).isNotNull();
        Set<String> leaving = Set.of(PLUGIN);
        assertThat(audits.outlook(leaving, true).orElseThrow().effect()).isEqualTo(AuditEffect.KEEP_HOLDS);

        try (Taking taking = audits.begin(leaving, true, true, audits.follows(leaving, true))) {
            host.uninstall(PLUGIN, false, "tester", taking::takeOver);
        }

        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit_legal_hold", Long.class))
                .isEqualTo(1);
    }
}
