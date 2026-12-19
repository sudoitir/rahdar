package io.github.sudoitir.rahdar.feature.sql;

/** A continuation cursor that is not valid for this operator and this search: edited, from another search, or foreign. */
public class InvalidCursorException extends RuntimeException {

    public InvalidCursorException() {
        super("This cursor does not belong to this search. Run the search again to get the next rows.");
    }
}
