package io.github.sudoitir.rahdar.feature.alerting;

import io.github.sudoitir.rahdar.kernel.lifecycle.DatabaseLimit;
import io.github.sudoitir.rahdar.kernel.lifecycle.LifecycleService;
import io.github.sudoitir.rahdar.kernel.lifecycle.LifecycleService.StoreState;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * {@code STORAGE_QUOTA} (ADR-0135): a store whose usage has passed its quota's warning share. A
 * store with no quota is never active, nor is the database without a size limit. The value is the share used, in percent.
 */
@Component
@RequiredArgsConstructor
class StorageQuotaSignal implements InstallationSignalSource {

    private final LifecycleService lifecycle;
    private final DatabaseLimit database;

    @Override
    public String condition() {
        return "STORAGE_QUOTA";
    }

    @Override
    public AlertCondition.Evaluation evaluate() {
        Set<String> universe = new HashSet<>();
        Map<String, Double> active = new HashMap<>();
        Map<String, String> unknown = new HashMap<>();
        for (StoreState state : lifecycle.states()) {
            String id = state.store().id();
            if (state.usage() == null) {
                unknown.put(id, "its usage could not be read");
                continue;
            }
            universe.add(id);
            if (state.overWarning()) {
                active.put(id, state.quotaUsedPercent().doubleValue());
            }
        }
        universe.add(DatabaseLimit.SUBJECT);
        Integer used = database.size().usedPercent();
        if (used != null && used >= DatabaseLimit.WARN_PERCENT) {
            active.put(DatabaseLimit.SUBJECT, used.doubleValue());
        }
        return new AlertCondition.Evaluation(Set.copyOf(universe), Map.copyOf(active), Map.copyOf(unknown));
    }
}
