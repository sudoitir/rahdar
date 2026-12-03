package io.github.sudoitir.rahdar.feature.messages;

/**
 * A filter that names a field the content policy masks, from a caller without clear access (ADR-0241). Refused
 * before a record is read: a predicate is an oracle, so evaluating it would reveal the value the policy hides.
 */
public class FilterMaskedFieldException extends RuntimeException {

    private final String field;

    public FilterMaskedFieldException(String field) {
        super("This filter names " + field + ", which the content policy masks. Filtering on a masked field needs the"
                + " message:clear permission on this cluster; remove that predicate, or ask for the permission.");
        this.field = field;
    }

    public String field() {
        return field;
    }
}
