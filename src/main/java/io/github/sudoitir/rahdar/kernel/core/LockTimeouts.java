package io.github.sudoitir.rahdar.kernel.core;

import java.sql.SQLException;
import org.springframework.dao.DataAccessException;

/** Tells a statement that gave up waiting for a lock ({@code lock_timeout}) from one that failed. */
public final class LockTimeouts {

    private static final String LOCK_NOT_AVAILABLE = "55P03";

    private LockTimeouts() {}

    public static boolean is(DataAccessException e) {
        return e.getMostSpecificCause() instanceof SQLException sql && LOCK_NOT_AVAILABLE.equals(sql.getSQLState());
    }
}
