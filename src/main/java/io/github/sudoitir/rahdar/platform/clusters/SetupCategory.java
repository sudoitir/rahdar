package io.github.sudoitir.rahdar.platform.clusters;

/** The area of configuration a finding is about, as the screen groups them. */
public enum SetupCategory {
    HIGH_AVAILABILITY,
    CLUSTERING,
    DURABILITY,
    MESSAGE_SAFETY,
    SECURITY,
    /** What a later release of the system no longer takes. */
    UPGRADE
}
