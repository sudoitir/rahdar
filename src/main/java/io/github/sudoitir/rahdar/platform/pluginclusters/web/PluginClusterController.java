package io.github.sudoitir.rahdar.platform.pluginclusters.web;

import io.github.sudoitir.rahdar.kernel.core.PagedView;
import io.github.sudoitir.rahdar.kernel.core.ResourceQuery;
import io.github.sudoitir.rahdar.kernel.gate.HeldResponse;
import io.github.sudoitir.rahdar.platform.pluginclusters.PluginClusterEdit;
import io.github.sudoitir.rahdar.platform.pluginclusters.PluginClusterRegistration;
import io.github.sudoitir.rahdar.platform.pluginclusters.PluginClusterService;
import io.github.sudoitir.rahdar.platform.pluginclusters.PluginClusterViews.PluginClusterCheck;
import io.github.sudoitir.rahdar.platform.pluginclusters.PluginClusterViews.PluginClusterDetail;
import io.github.sudoitir.rahdar.platform.pluginclusters.PluginClusterViews.PluginClusterKindView;
import io.github.sudoitir.rahdar.platform.pluginclusters.PluginClusterViews.PluginClusterRemoval;
import io.github.sudoitir.rahdar.platform.pluginclusters.PluginClusterViews.PluginClusterSummary;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The clusters whose kind a plugin adds. The broker clusters are under {@code /clusters}. */
@RestController
@RequestMapping("/plugin-clusters")
@RequiredArgsConstructor
public class PluginClusterController {

    private final PluginClusterService service;

    /** @param environmentId null takes the cluster out of its environment */
    public record PluginClusterMove(@Schema(nullable = true) UUID environmentId) {}

    /** The kinds that can be registered now, with what each asks for. */
    @GetMapping("/kinds")
    public PagedView<PluginClusterKindView> kinds(
            @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
        return ResourceQuery.ofPage(page, size).paginate(service.kinds(), null);
    }

    @GetMapping
    public PagedView<PluginClusterSummary> list(
            @RequestParam(required = false) String kind,
            @RequestParam(required = false) UUID environmentId,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        return ResourceQuery.ofPage(page, size).paginate(service.list(kind, environmentId), null);
    }

    /** Registers a cluster that passes the check. {@code ?dryRun=true} only checks. */
    @ApiResponse(
            responseCode = "200",
            description = "dryRun=true: what the check found, nothing saved",
            content = @Content(schema = @Schema(implementation = PluginClusterCheck.class)))
    @ApiResponse(
            responseCode = "201",
            description = "cluster registered",
            content = @Content(schema = @Schema(implementation = PluginClusterDetail.class)))
    @HeldResponse
    @PostMapping
    public ResponseEntity<Object> register(
            @RequestBody PluginClusterRegistration registration, @RequestParam(defaultValue = "false") boolean dryRun) {
        return dryRun
                ? ResponseEntity.ok(service.check(registration))
                : ResponseEntity.status(HttpStatus.CREATED).body(service.register(registration));
    }

    @GetMapping("/{id}")
    public PluginClusterDetail get(@PathVariable UUID id) {
        return service.get(id);
    }

    /** Changes what is given. {@code ?dryRun=true} checks the changed connection and saves nothing. */
    @ApiResponse(
            responseCode = "200",
            description = "dryRun=true: what the check found, nothing saved; otherwise the saved cluster",
            content = @Content(schema = @Schema(oneOf = {PluginClusterCheck.class, PluginClusterDetail.class})))
    @HeldResponse
    @PatchMapping("/{id}")
    public Object update(
            @PathVariable UUID id,
            @RequestBody PluginClusterEdit edit,
            @RequestParam(defaultValue = "false") boolean dryRun) {
        return dryRun ? service.checkUpdate(id, edit) : service.update(id, edit);
    }

    @HeldResponse
    @PutMapping("/{id}/environment")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void move(@PathVariable UUID id, @RequestBody PluginClusterMove move) {
        service.move(id, move.environmentId());
    }

    /** Looks at the service now. Requests within ten seconds of each other ask it once, and within five minutes after a refused sign-in. */
    @PostMapping("/{id}/check")
    public PluginClusterDetail look(@PathVariable UUID id) {
        return service.look(id);
    }

    /** Forgets the cluster; the service itself is not touched. {@code ?dryRun=true} says what goes with it. */
    @ApiResponse(
            responseCode = "200",
            description = "dryRun=true: what removing it takes with it",
            content = @Content(schema = @Schema(implementation = PluginClusterRemoval.class)))
    @ApiResponse(responseCode = "204", description = "cluster removed", content = @Content)
    @HeldResponse
    @DeleteMapping("/{id}")
    public ResponseEntity<Object> delete(@PathVariable UUID id, @RequestParam(defaultValue = "false") boolean dryRun) {
        if (dryRun) {
            return ResponseEntity.ok(service.removal(id));
        }
        service.delete(id);
        return ResponseEntity.noContent().build();
    }
}
