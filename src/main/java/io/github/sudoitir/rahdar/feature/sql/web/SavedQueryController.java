package io.github.sudoitir.rahdar.feature.sql.web;

import io.github.sudoitir.rahdar.feature.sql.SavedQueryService;
import io.github.sudoitir.rahdar.feature.sql.SavedQueryService.Draft;
import io.github.sudoitir.rahdar.feature.sql.SavedQueryService.Saved;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.OwnerView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.SavedQueryRequest;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.SavedQueryView;
import io.github.sudoitir.rahdar.kernel.core.PagedView;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Saved searches: the caller's own and the ones shared with everyone (design 1.5). The text is in bodies only. */
@RestController
@RequestMapping("/sql/saved")
@RequiredArgsConstructor
public class SavedQueryController {

    private final SavedQueryService saved;

    @GetMapping
    public PagedView<SavedQueryView> list() {
        List<SavedQueryView> all =
                saved.list().stream().map(SavedQueryController::view).toList();
        return new PagedView<>(all, 1, Math.max(all.size(), 1), (long) all.size(), false);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public SavedQueryView create(@RequestBody SavedQueryRequest request) {
        return view(saved.create(draft(request)));
    }

    @PutMapping("/{id}")
    public SavedQueryView update(@PathVariable UUID id, @RequestBody SavedQueryRequest request) {
        return view(saved.update(id, draft(request)));
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID id) {
        saved.delete(id);
    }

    private static Draft draft(SavedQueryRequest request) {
        return new Draft(request.name(), request.query(), request.visibility());
    }

    private static SavedQueryView view(Saved s) {
        return new SavedQueryView(
                s.id(),
                s.name(),
                s.query(),
                s.visibility().name(),
                new OwnerView(s.ownerId(), s.ownerName()),
                s.mine(),
                s.updatedAt().toString(),
                s.hiddenClusters());
    }
}
