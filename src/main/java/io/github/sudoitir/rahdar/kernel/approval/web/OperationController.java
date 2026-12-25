package io.github.sudoitir.rahdar.kernel.approval.web;

import io.github.sudoitir.rahdar.kernel.approval.OperationState;
import io.github.sudoitir.rahdar.kernel.approval.OperationTypes;
import io.github.sudoitir.rahdar.kernel.approval.Operations;
import io.github.sudoitir.rahdar.kernel.core.PagedView;
import io.github.sudoitir.rahdar.kernel.gate.HeldResponse;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Every change made through Rahdar, by whoever and from wherever: what it was, and how it ended. */
@RestController
@RequestMapping("/operations")
@RequiredArgsConstructor
public class OperationController {

    private static final int MAX_SIZE = 500;

    private final Operations operations;
    private final OperationTypes types;

    /** Newest first. {@code cursor} is the {@code next} of the page before. */
    @GetMapping
    public OperationViews.OperationPageView list(
            @RequestParam(defaultValue = "MINE") Operations.Scope scope,
            @RequestParam(required = false) UUID clusterId,
            @RequestParam(required = false) String type,
            @RequestParam(required = false) Set<OperationState> state,
            @RequestParam(required = false) UUID cursor,
            @RequestParam(defaultValue = "50") int size) {
        if (size < 1 || size > MAX_SIZE) {
            throw new IllegalArgumentException("size must be between 1 and " + MAX_SIZE + ".");
        }
        return OperationViews.OperationPageView.of(
                operations.list(scope, clusterId, type, state == null ? Set.of() : state, cursor, size), size);
    }

    /** The operations that can be previewed and run by their type, each with what it takes. */
    @GetMapping("/types")
    public PagedView<OperationViews.OperationTypeView> types() {
        List<OperationViews.OperationTypeView> all =
                types.list().stream().map(OperationViews.OperationTypeView::of).toList();
        return new PagedView<>(all, 1, all.size(), (long) all.size(), false);
    }

    /** What the operation would do now, without doing it: its effect, and whether it would run or be held. */
    @PostMapping("/types/{type}/preview")
    public OperationViews.OperationPlanView preview(
            @PathVariable String type, @RequestBody OperationViews.OperationPreviewRequest request) {
        return OperationViews.OperationPlanView.of(types.preview(type, request.input()));
    }

    /**
     * Runs the operation the preview described and answers with its record. It is refused when what it acts on changed
     * since, or when the input is not the one previewed.
     */
    @HeldResponse
    @PostMapping("/types/{type}/run")
    public OperationViews.OperationDetailView run(
            @PathVariable String type, @RequestBody OperationViews.OperationRunRequest request) {
        return OperationViews.OperationDetailView.of(
                types.run(type, request.input(), request.etag(), request.atMost()));
    }

    @GetMapping("/{id}")
    public OperationViews.OperationDetailView get(@PathVariable UUID id) {
        return OperationViews.OperationDetailView.of(operations.get(id));
    }
}
