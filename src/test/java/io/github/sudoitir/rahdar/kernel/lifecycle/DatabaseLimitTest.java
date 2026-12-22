package io.github.sudoitir.rahdar.kernel.lifecycle;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.settings.SettingsService;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

/** A database near its size limit gives up its cheapest history first, and only as much as it takes. */
class DatabaseLimitTest {

    private static final long GB = 1_000_000_000L;

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final SettingsService settings = mock(SettingsService.class);
    private final LifecycleRegistry registry = mock(LifecycleRegistry.class);
    private final AuditService audit = mock(AuditService.class);
    private final AuditEvent event = mock(AuditEvent.class);
    private final DatabaseLimit limit = new DatabaseLimit(jdbc, settings, registry, audit, Clock.systemUTC());

    private final List<String> dropped = new ArrayList<>();
    private long bytes;

    /** A store that frees one GB a time. */
    private class Store implements ManagedStore {
        private final String id;
        private final int order;
        private int left;

        Store(String id, int order, int left) {
            this.id = id;
            this.order = order;
            this.left = left;
        }

        @Override
        public StoreDef def() {
            return new StoreDef(id, id, List.of(id), StoreDef.QuotaUnit.BYTES, null, Duration.ofDays(1), null);
        }

        @Override
        public StoreUsage usage() {
            return new StoreUsage(0, left * GB);
        }

        @Override
        public PurgeEstimate preview(Instant cutoff) {
            return new PurgeEstimate(0, 0);
        }

        @Override
        public long purgeBatch(Instant cutoff, int limit) {
            return 0;
        }

        @Override
        public long trimOldestBytes(long excessBytes, int limit) {
            if (left == 0) {
                return 0;
            }
            left--;
            bytes -= GB;
            dropped.add(id);
            return GB;
        }

        @Override
        public int reclaimOrder() {
            return order;
        }
    }

    @BeforeEach
    void setUp() {
        when(jdbc.queryForObject(anyString(), eq(Long.class))).thenAnswer(_ -> bytes);
        when(settings.intValue(LifecycleSettings.DATABASE_LIMIT)).thenReturn(100);
        when(audit.begin(any(), anyString(), anyString(), anyString(), any(), any(), anyMap(), eq(false)))
                .thenReturn(event);
        List<RegisteredStore> stores = List.of(
                new RegisteredStore("audit", RegisteredStore.CORE, new Store("audit", 0, 50), null),
                new RegisteredStore("history", RegisteredStore.CORE, new Store("history", 30, 50), null),
                new RegisteredStore("samples", RegisteredStore.CORE, new Store("samples", 10, 4), null));
        when(registry.all()).thenReturn(stores);
    }

    @Test
    void theCheapestStoreGoesFirstAndOnlyAsMuchAsItTakes() {
        bytes = 97 * GB;

        limit.enforce();

        assertThat(dropped)
                .containsExactly("samples", "samples", "samples", "samples", "history", "history", "history");
        assertThat(bytes).isEqualTo(90 * GB);
        verify(audit).succeed(event, 4 * GB);
        verify(audit).succeed(event, 3 * GB);
    }

    @Test
    void nothingIsRemovedBelowTheThreshold() {
        bytes = 94 * GB;

        limit.enforce();

        assertThat(dropped).isEmpty();
        assertThat(limit.size().usedPercent()).isEqualTo(94);
    }

    @Test
    void aLimitBelowWhatTheDatabaseHoldsRemovesNothing() {
        bytes = 300 * GB;

        limit.enforce();

        assertThat(dropped).isEmpty();
        verify(audit, never()).begin(any(), anyString(), anyString(), anyString(), any(), any(), anyMap(), eq(false));
    }

    @Test
    void withoutALimitThereIsNoShare() {
        when(settings.intValue(LifecycleSettings.DATABASE_LIMIT)).thenReturn(0);
        bytes = 300 * GB;

        limit.enforce();

        assertThat(limit.size().usedPercent()).isNull();
        assertThat(dropped).isEmpty();
    }

    @Test
    void aStoreWithNothingLeftIsNotAuditedAgainEveryFiveMinutes() {
        when(registry.all())
                .thenReturn(List.of(
                        new RegisteredStore("samples", RegisteredStore.CORE, new Store("samples", 10, 0), null)));
        bytes = 97 * GB;

        limit.enforce();
        limit.enforce();
        limit.enforce();

        verify(audit, times(1)).begin(any(), anyString(), anyString(), anyString(), any(), any(), anyMap(), eq(false));
    }

    @Test
    void aStoreThatFailsKeepsNoOtherFromGivingUpItsData() {
        Store broken = new Store("plugin.broken", 5, 9) {
            @Override
            public int reclaimOrder() {
                throw new IllegalStateException("unloading");
            }
        };
        when(registry.all())
                .thenReturn(List.of(
                        new RegisteredStore("plugin.broken", RegisteredStore.CORE, broken, null),
                        new RegisteredStore("samples", RegisteredStore.CORE, new Store("samples", 10, 20), null)));
        bytes = 97 * GB;

        limit.enforce();

        assertThat(dropped).hasSize(7).containsOnly("samples");
    }
}
