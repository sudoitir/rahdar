package io.github.sudoitir.rahdar.kernel.core;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.function.Function;
import org.springframework.data.domain.Page;

/**
 * A page of any listing (ADR-0149). {@code count} is the total across all nodes, not the page size, and is
 * null only where the total is unknown; {@code hasNext} says whether another page follows either way.
 */
public record PagedView<T>(
        @Schema(requiredMode = REQUIRED) List<T> data,
        @Schema(requiredMode = REQUIRED) int page,
        @Schema(requiredMode = REQUIRED) int pageSize,

        @Schema(nullable = true, description = "The total across all pages; null when it is not known.")
        Long count,

        @Schema(requiredMode = REQUIRED) boolean hasNext,

        @JsonInclude(JsonInclude.Include.NON_EMPTY) @Schema(description = ListGap.GAPS)
        List<ListGap> gaps) {

    public PagedView {
        gaps = gaps == null ? List.of() : List.copyOf(gaps);
    }

    /** A page that is not known to leave anything out. */
    public PagedView(List<T> data, int page, int pageSize, Long count, boolean hasNext) {
        this(data, page, pageSize, count, hasNext, List.of());
    }

    /** A page of a table read with a Spring Data {@code Page} (1-based {@code page} on the wire). */
    public static <S, T> PagedView<T> of(Page<S> result, Function<S, T> map) {
        return new PagedView<>(
                result.getContent().stream().map(map).toList(),
                result.getNumber() + 1,
                result.getSize(),
                result.getTotalElements(),
                result.hasNext());
    }

    /** A list that is always answered complete, as the one page it is. */
    public static <T> PagedView<T> whole(List<T> data) {
        return new PagedView<>(data, 1, data.size(), (long) data.size(), false);
    }

    public <R> PagedView<R> map(Function<T, R> f) {
        return new PagedView<>(data.stream().map(f).toList(), page, pageSize, count, hasNext, gaps);
    }

    /** The same page, saying why its list may be shorter than the truth. */
    public PagedView<T> withGaps(List<ListGap> found) {
        return new PagedView<>(data, page, pageSize, count, hasNext, found);
    }
}
