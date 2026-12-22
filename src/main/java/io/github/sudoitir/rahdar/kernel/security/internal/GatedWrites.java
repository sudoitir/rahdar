package io.github.sudoitir.rahdar.kernel.security.internal;

import io.github.sudoitir.rahdar.kernel.gate.SeenState;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Wraps what a gated service method does once the gate lets it through. The gate must be called outside any
 * transaction, so the write opens its own, and only one access change writes at a time: what it compares stays true
 * until it commits.
 */
@Component
@RequiredArgsConstructor
class GatedWrites {

    private final TransactionTemplate tx;
    private final AccessChangeLock oneAtATime;

    <T> Supplier<T> inTx(Supplier<T> write) {
        return () -> tx.execute(status -> {
            oneAtATime.take();
            return write.get();
        });
    }

    Supplier<Void> inTxVoid(Runnable write) {
        return inTx(() -> {
            write.run();
            return null;
        });
    }

    /**
     * The write, refused when the state is no longer the one that was seen: a provider can take seconds to answer, and
     * the gate compared before it asked.
     */
    <T> Supplier<T> inTx(String seen, Supplier<String> now, Supplier<T> write) {
        return inTx(() -> {
            SeenState.requireSameKey(seen, now.get());
            return write.get();
        });
    }

    Supplier<Void> inTxVoid(String seen, Supplier<String> now, Runnable write) {
        return inTx(seen, now, () -> {
            write.run();
            return null;
        });
    }
}
