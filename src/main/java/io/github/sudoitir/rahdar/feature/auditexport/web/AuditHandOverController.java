package io.github.sudoitir.rahdar.feature.auditexport.web;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.github.sudoitir.rahdar.feature.auditexport.HandOverAdministration;
import io.github.sudoitir.rahdar.feature.auditexport.HandOverAdministration.Standing;
import io.github.sudoitir.rahdar.kernel.audit.AuditSwitch.AuditOutlook;
import io.github.sudoitir.rahdar.kernel.core.PagedView;
import io.github.sudoitir.rahdar.kernel.core.ResourceQuery;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Going on with the audit records of a plugin, for whoever holds {@code audit:chain}, {@code audit:forward} and {@code
 * audit:hold}, which the service checks. Disabling the plugin is the switch.
 */
@RestController
@RequestMapping("/audit-hand-overs")
@RequiredArgsConstructor
public class AuditHandOverController {

    private final HandOverAdministration administration;

    /** The plugins that can hand over, are doing it, or have done it, and what follows for each when it is disabled. */
    @GetMapping
    public PagedView<AuditHandOverView> list(
            @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
        return ResourceQuery.ofPage(page, size)
                .paginate(
                        administration.list().stream()
                                .map(AuditHandOverView::of)
                                .toList(),
                        null);
    }

    /** Keeps the plugin's holds as legal holds at once and copies its chain in the background. The plugin goes on. */
    @PostMapping("/{pluginId}/start")
    public AuditHandOverView start(@PathVariable String pluginId) {
        return AuditHandOverView.of(administration.start(pluginId));
    }

    /** Deletes the copy. The holds that were kept stay until each is released. */
    @DeleteMapping("/{pluginId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void giveUp(@PathVariable String pluginId) {
        administration.giveUp(pluginId);
    }

    public record AuditHandOverView(
            @Schema(requiredMode = REQUIRED) String pluginId,
            @Schema(nullable = true) Instant startedAt,

            @Schema(nullable = true, description = "When it was done. The plugin cannot be enabled again.")
            Instant doneAt,

            @Schema(
                    nullable = true,
                    description =
                            "What follows when the plugin is disabled. Absent once it is done, and while the plugin"
                                    + " does not run.")
            AuditOutlook outlook) {

        static AuditHandOverView of(Standing standing) {
            return new AuditHandOverView(
                    standing.pluginId(), standing.startedAt(), standing.doneAt(), standing.outlook());
        }
    }
}
