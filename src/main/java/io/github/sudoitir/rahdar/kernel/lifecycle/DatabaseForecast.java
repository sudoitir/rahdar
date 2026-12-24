package io.github.sudoitir.rahdar.kernel.lifecycle;

import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** When Rahdar's own database reaches the limit set for it, at the rate its tables grew in the last week. */
@Component
@RequiredArgsConstructor
public class DatabaseForecast {

    private final DatabaseLimit limit;
    private final StorageHealthService health;

    /** @param daysToLimit null without a limit, without growth, and until a week of sizes was sampled */
    public record Forecast(
            @Nullable Integer usedPercent, @Nullable Long daysToLimit) {}

    /** For callers that checked {@link DataPermissions#DATA_READ} themselves. */
    public Forecast forecast() {
        DatabaseLimit.Size size = limit.size();
        return new Forecast(
                size.usedPercent(), size.limitBytes() == null ? null : daysToLimit(size, growth(health.health())));
    }

    /** What the tables grew by in a week; null until one was sampled that long ago. */
    public static @Nullable Long growth(List<StorageHealthService.TableHealth> tables) {
        List<Long> grown = tables.stream()
                .map(StorageHealthService.TableHealth::growthBytes)
                .filter(Objects::nonNull)
                .toList();
        return grown.isEmpty()
                ? null
                : grown.stream().mapToLong(Long::longValue).sum();
    }

    public static @Nullable Long daysToLimit(DatabaseLimit.Size size, @Nullable Long growth) {
        return size.limitBytes() == null || growth == null || growth <= 0
                ? null
                : Math.max(0, (long) ((size.limitBytes() - size.bytes()) * 7.0 / growth));
    }
}
