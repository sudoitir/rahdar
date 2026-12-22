package io.github.sudoitir.rahdar.kernel.security.internal;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * One access change at a time where it counts who is left: the last administrator, and the approvers. Two changes that
 * each take one of two people away would otherwise both count the other one. Taken before counting, and held until the
 * transaction ends.
 */
@Component
@RequiredArgsConstructor
class AccessChangeLock {

    private static final String KEY = "access.change";

    private final JdbcTemplate jdbc;

    void take() {
        jdbc.query("SELECT pg_advisory_xact_lock(hashtext(?))", rs -> {}, KEY);
    }
}
