package io.github.sudoitir.rahdar.kernel.core;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.function.Function;

/**
 * A page of a listing that is read by cursor alone: it has no page number and no total. A page that says more than
 * its rows keeps a record of its own with these same fields.
 *
 * @param pageSize the most rows this page could hold
 * @param next the cursor of the page after this one; null on the last page
 */
public record CursorPage<T>(
        @Schema(requiredMode = REQUIRED) List<T> data,
        @Schema(requiredMode = REQUIRED) int pageSize,
        @Schema(requiredMode = REQUIRED) boolean hasNext,

        @Schema(nullable = true, description = CursorPage.NEXT)
        String next,

        @JsonInclude(JsonInclude.Include.NON_EMPTY) @Schema(description = ListGap.GAPS)
        List<ListGap> gaps) {

    public CursorPage {
        gaps = gaps == null ? List.of() : List.copyOf(gaps);
    }

    /** What {@code next} is, for every record that has one. */
    public static final String NEXT = "Pass as `cursor` for the page that follows; null on the last page.";

    /** A page whose {@code next} says whether another follows. */
    public static <T> CursorPage<T> of(List<T> data, int pageSize, String next) {
        return new CursorPage<>(data, pageSize, next != null, next, List.of());
    }

    /**
     * The page size a caller asked for: {@value ResourceQuery#DEFAULT_SIZE} when absent, and refused
     * ({@code invalid-value}) outside 1 to {@value ResourceQuery#MAX_SIZE}, as {@link ResourceQuery} does.
     */
    public static int size(Integer asked) {
        return ResourceQuery.ofPage(null, asked).size();
    }

    public <R> CursorPage<R> map(Function<T, R> f) {
        return new CursorPage<>(data.stream().map(f).toList(), pageSize, hasNext, next, gaps);
    }

    /** The same page, saying why its list may be shorter than the truth. */
    public CursorPage<T> withGaps(List<ListGap> found) {
        return new CursorPage<>(data, pageSize, hasNext, next, found);
    }
}
