package io.github.sudoitir.rahdar.feature.sql;

import java.util.List;

/**
 * A search that cannot run as written: the text does not parse, or it names something that does not exist for the
 * caller. It carries every finding with its place and its fixes, so the editor can mark each one.
 */
public class InvalidSearchException extends RuntimeException {

    private final transient List<QueryMark> marks;

    public InvalidSearchException(List<QueryMark> marks) {
        super(marks.isEmpty() ? "The search cannot run." : marks.getFirst().message());
        this.marks = List.copyOf(marks);
    }

    public List<QueryMark> marks() {
        return marks;
    }
}
