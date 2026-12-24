package io.github.sudoitir.rahdar.kernel.lifecycle;

import io.github.sudoitir.rahdar.kernel.jobs.ScheduledJob;
import io.github.sudoitir.rahdar.kernel.lifecycle.partition.PartitionMaintainer;
import io.github.sudoitir.rahdar.kernel.lifecycle.partition.PartitionSpec;
import io.github.sudoitir.rahdar.kernel.settings.SettingsService;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class LifecycleJobs {

    static final String HOUSEKEEPING = "housekeeping";

    @Bean
    ScheduledJob housekeepingJob(Housekeeper housekeeper, SettingsService settings) {
        return ScheduledJob.cron(
                HOUSEKEEPING,
                LifecycleModule.ID,
                ScheduledJob.Scope.INSTALLATION,
                () -> settings.value(LifecycleSettings.HOUSEKEEPING_CRON),
                housekeeper::purgeAll);
    }

    /** Interrupted drops undone, partitions ahead, closed ones frozen, parents analyzed; the same work runs once at start-up (ADR-0193). */
    @Bean
    ScheduledJob partitionsJob(PartitionMaintainer maintainer) {
        return ScheduledJob.fixedDelay(
                "partitions",
                LifecycleModule.ID,
                ScheduledJob.Scope.INSTALLATION,
                () -> Duration.ofHours(1),
                maintainer::maintain);
    }

    /** The audit trail is partitioned by month (ADR-0190, ADR-0193). */
    @Bean
    PartitionSpec auditEventPartitions() {
        return AuditStore.PARTITIONS;
    }

    /** Often, as a disk fills in hours; without a limit it reads one setting. */
    @Bean
    ScheduledJob databaseLimitJob(DatabaseLimit limit) {
        return ScheduledJob.fixedDelay(
                        "database-limit",
                        LifecycleModule.ID,
                        ScheduledJob.Scope.INSTALLATION,
                        () -> Duration.ofMinutes(5),
                        limit::enforce)
                .withTimeout(() -> Duration.ofHours(1));
    }

    @Bean
    ScheduledJob storageSampleJob(StorageHealthService health, SettingsService settings) {
        return ScheduledJob.cron(
                "storage-sample",
                LifecycleModule.ID,
                ScheduledJob.Scope.INSTALLATION,
                () -> settings.value(LifecycleSettings.STORAGE_SAMPLE_CRON),
                health::sample);
    }
}
