import { Stat } from '../../ui/Stat.tsx';
import type { EstateMeasure, EstateOverview } from './api.ts';
import classes from './Overview.module.css';

/** "Estimate · reason"; a reason that already opens with an estimate word stands alone. */
function estimateCaption(reason: string | null | undefined): string {
  if (!reason) return 'Estimate';
  return /^estimat/i.test(reason) ? reason : `Estimate · ${reason}`;
}

/** One total: the figure, and in words whether it is exact or an estimate and why. Unknown reads "Unavailable". */
function Total({ label, measure }: Readonly<{ label: string; measure: EstateMeasure }>) {
  const unknown = measure.accuracy === 'UNAVAILABLE' || measure.value == null;
  const estimate = measure.accuracy === 'ESTIMATE';
  let figure: string | null = null;
  if (!unknown) figure = `${estimate ? '≈ ' : ''}${measure.value?.toLocaleString()}`;
  let caption: string | null = null;
  if (!unknown) caption = estimate ? estimateCaption(measure.reason) : 'Exact';
  return (
    <div>
      <Stat label={label} value={figure} unavailableReason={measure.reason ?? 'It could not be read.'} />
      {caption ? <p className={classes.caption}>{caption}</p> : null}
    </div>
  );
}

/** The estate's clusters, backlog, in-flight messages and consumers, summed over the clusters that could be read. */
export function Totals({ overview }: Readonly<{ overview: EstateOverview }>) {
  const { totals } = overview;
  return (
    <section className={classes.totals} aria-label="Totals">
      <div>
        <Stat label="Clusters" value={totals.clusters.toLocaleString()} />
        <p className={classes.caption}>Exact</p>
      </div>
      <Total label="Backlog" measure={totals.backlog} />
      <Total label="In flight" measure={totals.inFlight} />
      <Total label="Consumers" measure={totals.consumers} />
    </section>
  );
}
