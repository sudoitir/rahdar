package io.github.sudoitir.rahdar.feature.alerting.web;

import io.github.sudoitir.rahdar.feature.alerting.ApprovalRouteService;
import io.github.sudoitir.rahdar.feature.alerting.web.ApprovalRouteViews.ApprovalNoticeRouteRequest;
import io.github.sudoitir.rahdar.feature.alerting.web.ApprovalRouteViews.ApprovalNoticeRouteView;
import io.github.sudoitir.rahdar.kernel.core.CursorPage;
import io.github.sudoitir.rahdar.kernel.gate.HeldResponse;
import jakarta.validation.Valid;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Which notification channel is told about approval requests: at most one route for each channel. */
@RestController
@RequestMapping("/approval-notice-routes")
@RequiredArgsConstructor
public class ApprovalRoutesController {

    private final ApprovalRouteService routes;

    /** The channels that are told, by name. A channel without a route is told nothing. */
    @GetMapping
    public CursorPage<ApprovalNoticeRouteView> list(
            @RequestParam(required = false) UUID cursor, @RequestParam(required = false) Integer size) {
        return routes.list(cursor, CursorPage.size(size));
    }

    @GetMapping("/{channelId}")
    public ApprovalNoticeRouteView get(@PathVariable UUID channelId) {
        return routes.get(channelId);
    }

    /** Makes the channel's route, or replaces what it says. */
    @HeldResponse
    @PutMapping("/{channelId}")
    public ApprovalNoticeRouteView set(
            @PathVariable UUID channelId, @Valid @RequestBody ApprovalNoticeRouteRequest request) {
        return routes.set(channelId, request);
    }

    /** The channel is told nothing about approval requests afterwards. */
    @HeldResponse
    @DeleteMapping("/{channelId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID channelId) {
        routes.delete(channelId);
    }
}
