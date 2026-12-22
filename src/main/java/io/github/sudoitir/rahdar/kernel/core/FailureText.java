package io.github.sudoitir.rahdar.kernel.core;

import jakarta.persistence.PersistenceException;
import org.springframework.dao.DataAccessException;

/**
 * What may be kept of why something failed. A database error quotes the statement and the values it was given, so only
 * its kind is kept.
 */
public final class FailureText {

    private FailureText() {}

    public static String of(Throwable failure) {
        boolean quotesValues = failure instanceof DataAccessException || failure instanceof PersistenceException;
        return failure.getMessage() == null || quotesValues ? failure.getClass().getSimpleName() : failure.getMessage();
    }
}
