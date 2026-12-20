package io.github.sudoitir.rahdar.feature.diagnostics;

import io.github.sudoitir.rahdar.kernel.core.SecretRedactor;
import io.github.sudoitir.rahdar.kernel.plugin.CalVer;
import io.github.sudoitir.rahdar.kernel.plugin.RahdarVersion;
import io.github.sudoitir.rahdar.kernel.replica.ReplicaRegistry;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;

/**
 * Writes a console error report as one {@code WARN} event of the logger {@code rahdar.console}, with its structured
 * fields in the MDC for that one call, so Boot's structured JSON and the OpenTelemetry appender carry them. The
 * whole message and every field pass {@link SecretRedactor} (ADR-0271).
 */
@Component
public class ConsoleErrorLog {

    /** The logger name operators filter on. */
    public static final String LOGGER = "rahdar.console";

    private static final Logger LOG = LoggerFactory.getLogger(LOGGER);

    private final ReplicaRegistry replicas;
    private final RahdarVersion version;

    public ConsoleErrorLog(ReplicaRegistry replicas, RahdarVersion version) {
        this.replicas = replicas;
        this.version = version;
    }

    /**
     * @param stack the frame lines, each already four spaces, {@code at } and the frame
     */
    public void write(ConsoleErrorReport report, List<String> stack, String userId, String userAgent) {
        String browser = ConsoleErrorReports.browser(userAgent);
        String replica = String.valueOf(replicas.id());
        String serverBuild = version.current().map(CalVer::toString).orElse(null);
        boolean stale =
                serverBuild != null && report.clientBuild() != null && !serverBuild.equals(report.clientBuild());

        StringBuilder line = new StringBuilder("Console error in ")
                .append(report.route() == null ? "unknown route" : report.route())
                .append(": ")
                .append(report.message())
                .append(" (user ")
                .append(userId)
                .append(", build ")
                .append(report.clientBuild() == null ? "unknown" : report.clientBuild())
                .append(", ")
                .append(browser)
                .append(", replica ")
                .append(replica);
        if (report.repeats() > 0) {
            line.append(", ").append(report.repeats()).append(" repeats");
        }
        if (stale) {
            line.append(", stale tab: server build ").append(serverBuild);
        }
        line.append(')');
        for (String frame : stack) {
            line.append('\n').append(frame);
        }

        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("console.kind", report.kind().name());
        fields.put("console.route", report.route());
        fields.put("console.user", userId);
        fields.put("console.clientBuild", report.clientBuild());
        fields.put("console.serverBuild", serverBuild);
        fields.put("console.browser", browser);
        fields.put("console.userAgent", userAgent);
        fields.put("console.repeats", String.valueOf(report.repeats()));
        fields.put("console.occurredAt", report.occurredAt());
        fields.put("console.staleTab", stale ? "true" : null);
        fields.put("replica.id", replica);
        List<MDC.MDCCloseable> open = new ArrayList<>();
        try {
            fields.forEach((key, value) -> {
                if (value != null) {
                    open.add(MDC.putCloseable(key, SecretRedactor.redact(value)));
                }
            });
            // The client's text is an argument, never the pattern, so a "{}" in a message stays literal.
            LOG.warn("{}", SecretRedactor.redact(line.toString()));
        } finally {
            open.forEach(MDC.MDCCloseable::close);
        }
    }

    /** The one summary line for the reports refused in the last minute. */
    public void dropped(int count) {
        LOG.warn("Dropped {} console error reports in the last minute (rate limit)", count);
    }
}
