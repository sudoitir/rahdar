package io.github.sudoitir.rahdar.platform.scrape;

import io.github.sudoitir.rahdar.kernel.settings.SettingDef;
import io.github.sudoitir.rahdar.kernel.settings.SettingDef.Kind;
import io.github.sudoitir.rahdar.kernel.settings.SettingsContribution;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Scrape cadence (ADR-0015, ADR-0048). */
@Component
@RequiredArgsConstructor
public class ScrapeSettings implements SettingsContribution {

    public static final String TIER_A = "scrape.tier-a-interval";
    public static final String TIER_B = "scrape.tier-b-interval";
    public static final String TIER_C = "scrape.tier-c-interval";
    public static final String DISCOVERY = "scrape.discovery-interval";

    private static final String GROUP_SCRAPE = "Scrape";

    private final ScrapeProperties scrape;

    @Override
    public String featureId() {
        return "scrape";
    }

    @Override
    public List<SettingDef> settings() {
        return List.of(
                new SettingDef(
                        TIER_A,
                        GROUP_SCRAPE,
                        "Tier A interval",
                        "HA state, topology and split-brain corroboration.",
                        Kind.DURATION,
                        () -> scrape.tierAInterval().toString(),
                        null),
                new SettingDef(
                        TIER_B,
                        GROUP_SCRAPE,
                        "Tier B interval",
                        "Reads up to 1,000 queues of each Artemis node, larger ones in turn, and every queue of the other systems.",
                        Kind.DURATION,
                        () -> scrape.tierBInterval().toString(),
                        null),
                new SettingDef(
                        TIER_C,
                        GROUP_SCRAPE,
                        "Tier C interval",
                        "Full queue sweep: every page of every node each tick.",
                        Kind.DURATION,
                        () -> scrape.tierCInterval().toString(),
                        null),
                new SettingDef(
                        DISCOVERY,
                        GROUP_SCRAPE,
                        "Discovery interval",
                        "Re-read each cluster's topology, so a broker that joins appears on its own.",
                        Kind.DURATION,
                        () -> scrape.discoveryInterval().toString(),
                        null));
    }
}
