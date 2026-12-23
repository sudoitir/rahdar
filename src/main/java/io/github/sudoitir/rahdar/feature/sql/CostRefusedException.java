package io.github.sudoitir.rahdar.feature.sql;

/**
 * A query whose estimated cost is over the ceiling (ADR-0058 D6). It is refused
 * before the first broker call rather than started and truncated: a truncated result
 * looks exactly like a complete one, and an operator mid-incident reads it as "the
 * message is not there".
 */
public class CostRefusedException extends RuntimeException {

    private final long estimate;
    private final long ceiling;
    private final String hint;
    private final transient java.util.List<QueryMark.Fix> fixes;

    public CostRefusedException(long estimate, long ceiling, String hint) {
        this(estimate, ceiling, hint, java.util.List.of());
    }

    /** Refused with the edits that would bring it under the ceiling. */
    public CostRefusedException(long estimate, long ceiling, String hint, java.util.List<QueryMark.Fix> fixes) {
        this(
                "This query would examine about " + estimate + " messages, over the ceiling of " + ceiling + ".",
                estimate,
                ceiling,
                hint,
                fixes);
    }

    /** Refused for {@code reason}, which names the bound that was passed: the messages to examine, or the queues to read. */
    public CostRefusedException(
            String reason, long estimate, long ceiling, String hint, java.util.List<QueryMark.Fix> fixes) {
        super(reason + " " + hint);
        this.estimate = estimate;
        this.ceiling = ceiling;
        this.hint = hint;
        this.fixes = java.util.List.copyOf(fixes);
    }

    public java.util.List<QueryMark.Fix> fixes() {
        return fixes;
    }

    public long estimate() {
        return estimate;
    }

    public long ceiling() {
        return ceiling;
    }

    public String hint() {
        return hint;
    }
}
