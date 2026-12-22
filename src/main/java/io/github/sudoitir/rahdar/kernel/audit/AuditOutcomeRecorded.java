package io.github.sudoitir.rahdar.kernel.audit;

import java.util.UUID;

/** An event of a recorded operation got its outcome, which is committed. Published on the thread that recorded it. */
public record AuditOutcomeRecorded(UUID operationId) {}
