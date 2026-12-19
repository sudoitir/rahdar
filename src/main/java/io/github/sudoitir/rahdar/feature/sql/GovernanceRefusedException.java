package io.github.sudoitir.rahdar.feature.sql;

/**
 * A query that filters or orders on a field the content policy masks, from a caller without clear
 * access (sql-console spec). Refused before execution: a predicate is an oracle, so evaluating it
 * would reveal the value the policy hides.
 */
public class GovernanceRefusedException extends RuntimeException {

    private final String field;
    private final String cluster;
    private final transient java.util.List<QueryMark> marks;

    public GovernanceRefusedException(String field) {
        this(field, null);
    }

    /** Refused on one cluster of several: the message names the field and the cluster. */
    public GovernanceRefusedException(String field, String cluster) {
        this(field, cluster, java.util.List.of());
    }

    /** Refused with the places in the text that name the field. */
    public GovernanceRefusedException(String field, String cluster, java.util.List<QueryMark> marks) {
        super("This query filters or groups on " + field + ", which the content policy masks"
                + (cluster == null ? "" : " on " + cluster) + ". Using a masked field needs the message:clear"
                + " permission on " + (cluster == null ? "this cluster" : "that cluster")
                + "; remove it from the query, or ask for the permission.");
        this.field = field;
        this.cluster = cluster;
        this.marks = java.util.List.copyOf(marks);
    }

    public java.util.List<QueryMark> marks() {
        return marks;
    }

    public String field() {
        return field;
    }

    /** The cluster the refusal is about, or null when the query read one cluster. */
    public String cluster() {
        return cluster;
    }
}
