package io.github.sudoitir.rahdar.feature.sql.web;

import io.github.sudoitir.rahdar.feature.sql.QueryHistory;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.HistoryItemView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.HistoryView;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.core.ResourceForbiddenException;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The caller's own search history (design 1.5). Another operator's entries are never listed and never found. */
@RestController
@RequestMapping("/sql/history")
@RequiredArgsConstructor
public class QueryHistoryController {

    private final QueryHistory history;
    private final ActorResolver actors;

    @GetMapping
    public HistoryView list(
            @RequestParam(required = false) String before, @RequestParam(defaultValue = "50") int limit) {
        QueryHistory.Page page = history.list(caller(), before, limit);
        return new HistoryView(
                page.items().stream()
                        .map(i -> new HistoryItemView(
                                i.id(),
                                i.ranAt().toString(),
                                i.query(),
                                i.clusters(),
                                i.rows(),
                                i.outcome().name(),
                                i.durationMs()))
                        .toList(),
                page.next());
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID id) {
        if (!history.delete(caller(), id)) {
            throw new NotFoundException("history entry", id);
        }
    }

    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteAll() {
        history.deleteAll(caller());
    }

    private UUID caller() {
        UUID id = actors.resolve().userId();
        if (id == null) {
            throw new ResourceForbiddenException(
                    "sign-in", "search history", "own", "A search history belongs to a signed-in user.");
        }
        return id;
    }
}
