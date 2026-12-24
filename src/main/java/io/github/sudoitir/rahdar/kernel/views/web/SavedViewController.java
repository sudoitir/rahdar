package io.github.sudoitir.rahdar.kernel.views.web;

import io.github.sudoitir.rahdar.kernel.core.PagedView;
import io.github.sudoitir.rahdar.kernel.views.SavedView;
import io.github.sudoitir.rahdar.kernel.views.SavedView.Draft;
import io.github.sudoitir.rahdar.kernel.views.SavedViewService;
import io.github.sudoitir.rahdar.kernel.views.web.SavedViewViews.SavedViewRequest;
import io.github.sudoitir.rahdar.kernel.views.web.SavedViewViews.SavedViewView;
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

/** Saved views: the caller's own, and the ones shared with a team of theirs or with everyone. */
@RestController
@RequestMapping("/views")
@RequiredArgsConstructor
public class SavedViewController {

    private final SavedViewService views;

    @GetMapping
    public PagedView<SavedViewView> list() {
        List<SavedViewView> all =
                views.list().stream().map(SavedViewController::view).toList();
        return new PagedView<>(all, 1, Math.max(all.size(), 1), (long) all.size(), false);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public SavedViewView create(@RequestBody SavedViewRequest request) {
        return view(views.create(draft(request)));
    }

    @PutMapping("/{id}")
    public SavedViewView update(@PathVariable UUID id, @RequestBody SavedViewRequest request) {
        return view(views.update(id, draft(request)));
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID id) {
        views.delete(id);
    }

    private static Draft draft(SavedViewRequest request) {
        return new Draft(
                request.name(),
                request.page(),
                request.search(),
                request.tables(),
                request.audience(),
                request.teamId());
    }

    private static SavedViewView view(SavedView v) {
        return new SavedViewView(
                v.id(),
                v.name(),
                v.page(),
                v.search(),
                v.tables(),
                v.audience(),
                v.team(),
                v.ownerName(),
                v.mine(),
                v.updatedAt());
    }
}
