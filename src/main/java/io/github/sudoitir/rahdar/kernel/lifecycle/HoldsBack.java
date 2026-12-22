package io.github.sudoitir.rahdar.kernel.lifecycle;

import java.time.Instant;

/** A store of which some expired records are kept back, and which can say how many. */
interface HoldsBack {

    /** {@link ManagedStore#preview} together with what a purge would leave because something holds it. */
    LifecycleService.Preview previewWithHeld(Instant cutoff);
}
