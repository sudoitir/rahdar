package io.github.sudoitir.rahdar.kernel.approval.web;

import io.github.sudoitir.rahdar.kernel.approval.OperationState;
import io.github.sudoitir.rahdar.kernel.approval.Operations;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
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

    @GetMapping("/{id}")
    public OperationViews.OperationDetailView get(@PathVariable UUID id) {
        return OperationViews.OperationDetailView.of(operations.get(id));
    }
}
