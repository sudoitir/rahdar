package io.github.sudoitir.rahdar.feature.auditexport;

import java.util.List;

/** What a destination understands, and which secrets that takes. */
public enum AuditDestinationKind {
    SYSLOG(List.of()),
    WEBHOOK(List.of("signingKey")),
    SPLUNK_HEC(List.of("token")),
    /** One of the two; a password needs a user name beside it. */
    ELASTIC(List.of("apiKey", "password"));

    private final List<String> secretNames;

    AuditDestinationKind(List<String> secretNames) {
        this.secretNames = secretNames;
    }

    List<String> secretNames() {
        return secretNames;
    }

    /** What an approver and the audit trail call it. */
    String label() {
        return switch (this) {
            case SYSLOG -> "Syslog over TLS";
            case WEBHOOK -> "Webhook";
            case SPLUNK_HEC -> "Splunk HTTP Event Collector";
            case ELASTIC -> "Elasticsearch";
        };
    }
}
