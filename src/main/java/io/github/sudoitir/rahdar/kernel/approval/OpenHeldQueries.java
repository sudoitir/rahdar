package io.github.sudoitir.rahdar.kernel.approval;

import io.github.sudoitir.rahdar.kernel.gate.HeldOperationQueries;
import io.github.sudoitir.rahdar.kernel.gate.HeldOperationView;
import java.util.List;
import org.springframework.stereotype.Component;

/** {@link HeldOperationQueries} over the held-operation store. */
@Component
class OpenHeldQueries implements HeldOperationQueries {

    /** More open requests of one type than this are not marked; one requester may hold far fewer. */
    static final int LIMIT = 500;

    private final HeldStore store;
    private final Seals seals;

    OpenHeldQueries(HeldStore store, Seals seals) {
        this.store = store;
        this.seals = seals;
    }

    @Override
    public List<HeldOperationView> openByType(String type) {
        return store.openByType(type, LIMIT).stream().map(seals::view).toList();
    }
}
