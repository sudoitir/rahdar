package io.github.sudoitir.rahdar.kernel.approval;

import io.github.sudoitir.rahdar.kernel.gate.ApprovalProviderRegistry;
import io.github.sudoitir.rahdar.kernel.gate.ApproverPool;
import io.github.sudoitir.rahdar.kernel.plugin.PluginApi;
import io.github.sudoitir.rahdar.kernel.security.PermissionHolders;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * The {@link ApproverPool}: the enabled users the armed provider's approver permission reaches for the whole
 * installation, decided by the same access snapshots every request is (so a user who holds it through a team or a
 * directory group counts). It stops counting at a few more than the quorum, which is all anyone asks.
 */
@Component
@PluginApi
@RequiredArgsConstructor
class ApproverPools implements ApproverPool {

    private static final int COUNT_UP_TO = 50;

    private final ApprovalProviderRegistry providers;
    private final PermissionHolders holders;

    @Override
    public int size() {
        return providers.armedApproverPermission().map(this::holding).orElse(0);
    }

    /** How many hold {@code permission} for the whole installation, for a caller that knows which one it is. */
    int holding(String permission) {
        return holders.holders(null, permission, COUNT_UP_TO).size();
    }
}
