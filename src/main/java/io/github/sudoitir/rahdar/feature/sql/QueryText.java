package io.github.sudoitir.rahdar.feature.sql;

import io.github.sudoitir.rahdar.feature.messages.FilterSyntaxException.Span;
import io.github.sudoitir.rahdar.feature.sql.QueryMark.Range;
import java.util.ArrayList;
import java.util.List;
import net.sf.jsqlparser.parser.ASTNodeAccess;

/**
 * A query's text and the places in it. JSqlParser reports a node by line and column, counting a tab as one column and
 * a line break (LF, CR LF or CR) as the end of a line; the editor wants UTF-16 offsets into the same text. This turns
 * one into the other, and finds a word the parser gave no place for.
 */
final class QueryText {

    private final String text;
    private final List<Integer> lineStarts = new ArrayList<>();

    QueryText(String text) {
        this.text = text == null ? "" : text;
        lineStarts.add(0);
        for (int i = 0; i < this.text.length(); i++) {
            char c = this.text.charAt(i);
            boolean crlf = c == '\r' && i + 1 < this.text.length() && this.text.charAt(i + 1) == '\n';
            if (crlf) {
                i++;
            }
            if (c == '\n' || c == '\r') {
                lineStarts.add(i + 1);
            }
        }
    }

    String text() {
        return text;
    }

    /** The whole query without the white space around it; the place of a refusal that is about all of it. */
    Range whole() {
        int from = 0;
        int to = text.length();
        while (from < to && Character.isWhitespace(text.charAt(from))) {
            from++;
        }
        while (to > from && Character.isWhitespace(text.charAt(to - 1))) {
            to--;
        }
        return new Range(from, to);
    }

    String slice(Range range) {
        return text.substring(range.from(), range.to());
    }

    /** The place of a parsed node, or null for one the parser gave no place. */
    Range of(ASTNodeAccess node) {
        return of(Span.of(node));
    }

    Range of(Span span) {
        if (span == null) {
            return null;
        }
        int from = offset(span.beginLine(), span.beginColumn() - 1);
        int to = offset(span.endLine(), span.endColumn());
        return new Range(from, Math.max(from, to));
    }

    /** The place of a token at a line and column, {@code length} characters long (at least one). */
    Range at(int line, int column, int length) {
        int from = offset(line, column - 1);
        return new Range(from, Math.min(text.length(), from + Math.max(1, length)));
    }

    private int offset(int line, int column) {
        int index = Math.max(0, Math.min(line - 1, lineStarts.size() - 1));
        return Math.max(0, Math.min(text.length(), lineStarts.get(index) + column));
    }

    /**
     * The first place a word stands outside quotes, matched without regard to case and as a whole word; null when it
     * is not there. Quotes are single (a string) and double (an identifier).
     */
    Range word(String word) {
        return wordAfter(word, 0);
    }

    /** As {@link #word}, looking only from {@code start} on. */
    Range wordAfter(String word, int start) {
        char quote = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (quote != 0) {
                quote = c == quote ? 0 : quote;
            } else if (c == '\'' || c == '"') {
                quote = c;
            } else if (i >= start
                    && text.regionMatches(true, i, word, 0, word.length())
                    && (i == 0 || !isNameChar(text.charAt(i - 1)))
                    && (i + word.length() == text.length() || !isNameChar(text.charAt(i + word.length())))) {
                return new Range(i, i + word.length());
            }
        }
        return null;
    }

    private static boolean isNameChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '.';
    }
}
