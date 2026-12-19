package io.github.sudoitir.rahdar.feature.messages;

import net.sf.jsqlparser.parser.ASTNodeAccess;
import net.sf.jsqlparser.parser.Node;
import net.sf.jsqlparser.parser.Token;

/**
 * A filter or query that is not in the dialect (ADR-0058 D2, ADR-0241). Every rejection names the
 * offending construct, because a rejection is a routine event an operator reads
 * and acts on, not an error condition.
 *
 * <p>{@code suggestion} carries a near match from the {@link ColumnCatalogue} when
 * there is one, so a typo costs one keystroke rather than a trip to the help. {@code code} is the stable
 * mark code of the refusal ({@code UNKNOWN_COLUMN}, {@code UNKNOWN_FUNCTION}, {@code AGGREGATE_NOT_ALLOWED},
 * {@code NOT_IN_DIALECT}) and {@code span} where in the parsed text the construct sits; either is null when
 * the parser did not know.
 */
public class FilterSyntaxException extends RuntimeException {

    /** One-based lines and columns of the first and last character of a node, as the parser counts them. */
    public record Span(int beginLine, int beginColumn, int endLine, int endColumn) {

        /** The span of a parsed node, or null for a node that was not parsed from text. */
        public static Span of(ASTNodeAccess node) {
            Node ast = node == null ? null : node.getASTNode();
            if (ast == null) {
                return null;
            }
            Token first = ast.jjtGetFirstToken();
            Token last = ast.jjtGetLastToken();
            return first == null || last == null
                    ? null
                    : new Span(first.beginLine, first.beginColumn, last.endLine, last.endColumn);
        }
    }

    private final String offending;
    private final String suggestion;
    private final String code;
    private final Span span;

    public FilterSyntaxException(String message) {
        this(message, null, null);
    }

    public FilterSyntaxException(String message, String offending) {
        this(message, offending, null);
    }

    public FilterSyntaxException(String message, String offending, String suggestion) {
        this(message, offending, suggestion, null, null);
    }

    private FilterSyntaxException(String message, String offending, String suggestion, String code, Span span) {
        super(message);
        this.offending = offending;
        this.suggestion = suggestion;
        this.code = code;
        this.span = span;
    }

    public String offending() {
        return offending;
    }

    public String suggestion() {
        return suggestion;
    }

    public String code() {
        return code;
    }

    public Span span() {
        return span;
    }

    /** The same refusal under a stable code, unless it already has one. */
    public FilterSyntaxException withCode(String stableCode) {
        return code != null ? this : new FilterSyntaxException(getMessage(), offending, suggestion, stableCode, span);
    }

    /** The same refusal placed at a node, unless it is already placed: the innermost node wins. */
    public FilterSyntaxException at(ASTNodeAccess node) {
        Span found = span != null ? span : Span.of(node);
        return found == span ? this : new FilterSyntaxException(getMessage(), offending, suggestion, code, found);
    }

    /** The same refusal with another message and offending text, keeping its code and place. */
    public FilterSyntaxException reworded(String message, String newOffending) {
        return new FilterSyntaxException(message, newOffending, suggestion, code, span);
    }
}
