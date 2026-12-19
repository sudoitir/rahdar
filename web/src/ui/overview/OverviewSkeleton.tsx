import { ActivityList } from './ActivityList.tsx';
import { AttentionList } from './AttentionList.tsx';
import { FigureBand, type Figure } from './FigureBand.tsx';
import { HealthSummary } from './HealthSummary.tsx';
import { LoadingState } from '../LoadingState.tsx';
import { Section } from '../Section.tsx';
import classes from './OverviewSkeleton.module.css';

/** Seven tiles, the fifth (the rate) spanning two tracks; a no-break space holds the label's line. */
const PLACEHOLDERS: readonly Figure[] = Array.from({ length: 7 }, (_, i) => ({
  key: `figure-${i}`,
  label: '\u00a0',
  value: null,
  state: 'exact' as const,
  spark: i === 4 ? { values: [], description: '' } : null,
}));

/**
 * The Overview while it first loads: each region of the page at its final size, so nothing shifts when the figures
 * arrive. Each region's frame is a loading state that fades in after a short wait, never a bare spinner.
 */
export function OverviewSkeleton() {
  return (
    <div className={classes.root}>
      <HealthSummary verdict="" tone="neutral" facts={[]} notes={[]} loading />
      <AttentionList rows={[]} complete notes={[]} loading />
      <Section title="Key figures">
        <FigureBand label="Key figures" figures={PLACEHOLDERS} loading />
      </Section>
      <div className={classes.columns}>
        <ActivityList rows={[]} notes={[]} links={[]} loading />
        <Section title="Nodes">
          <LoadingState label="Loading the cluster's overview" blockSize="calc(var(--as-row-h) * 5)" />
        </Section>
      </div>
    </div>
  );
}
