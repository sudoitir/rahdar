package io.github.sudoitir.rahdar.kernel.approval;

import io.github.sudoitir.rahdar.kernel.gate.CanonicalJson;
import io.github.sudoitir.rahdar.kernel.gate.GateScope;
import io.github.sudoitir.rahdar.kernel.gate.GateTicket;
import io.github.sudoitir.rahdar.kernel.gate.PublishedOperationRegistry;
import io.github.sudoitir.rahdar.kernel.gate.WayBack;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/** Keeps the way back on the operation's record. */
@Component
@RequiredArgsConstructor
@Slf4j
class WaysBack implements WayBack {

    static final String TOO_LARGE = "It changed too much to be put back in one step.";

    private final PublishedOperationRegistry published;
    private final OperationStore store;

    @Override
    public void offer(String type, Record input, String note) {
        GateTicket ticket = GateScope.COVERED.isBound() ? GateScope.COVERED.get() : null;
        if (ticket == null || ticket.operationId() == null || !ticket.type().equals(type)) {
            return;
        }
        try {
            store.wayBack(ticket.operationId(), wayBack(input, note));
        } catch (RuntimeException e) {
            log.warn("operation id={} ran, and its way back could not be recorded", ticket.operationId(), e);
        }
    }

    private Map<String, Object> wayBack(Record input, String note) {
        if (input == null) {
            return OperationStore.wayBack(null, null, note);
        }
        // An operation may carry no more than this, and the way back is one.
        if (OperationStore.sizeOf(input) > CanonicalJson.MAX_BYTES) {
            return OperationStore.wayBack(null, null, TOO_LARGE);
        }
        return OperationStore.wayBack(published.typeOf(input.getClass()), input, note);
    }
}
