package io.github.sudoitir.rahdar.kernel.gate;

import io.github.sudoitir.rahdar.kernel.plugin.PluginApi;
import java.util.Objects;

/**
 * What an operation would do, estimated when it is requested and again before it runs.
 *
 * @param count how many {@code unit}s it affects
 * @param unit what is counted, such as "messages" or "queues"
 * @param etag a precondition Rahdar enforces as equality before running: a hash of the current
 *     values, of a bulk run's items, or the target's identity
 * @param detail a sentence for the approver, or {@code null}
 * @param countUnknown whether {@code count} is only a floor, usually 0, because the real number could not be read
 */
@PluginApi
public record Effect(long count, String unit, String etag, String detail, boolean countUnknown) {

    /** An effect whose count is known. */
    public Effect(long count, String unit, String etag, String detail) {
        this(count, unit, etag, detail, false);
    }

    public Effect {
        if (count < 0) {
            throw new IllegalArgumentException("count must not be negative");
        }
        Objects.requireNonNull(unit, "unit");
        Objects.requireNonNull(etag, "etag");
    }
}
