package io.github.sudoitir.rahdar.kernel.security;

import java.util.UUID;

/** The nil UUID `0001-baseline.sql` (kernel/security) uses as the scope id for a GLOBAL-scoped row. */
public final class ScopeIds {

    public static final UUID GLOBAL = UUID.fromString("00000000-0000-0000-0000-000000000000");

    private ScopeIds() {}

    /** The scope id a row is stored under: a GLOBAL row has only the one, whatever id was named with it. */
    public static UUID of(String scopeType, UUID scopeId) {
        return scopeId == null || "GLOBAL".equals(scopeType) ? GLOBAL : scopeId;
    }
}
