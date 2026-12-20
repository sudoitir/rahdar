import { ActivityList } from './ActivityList.tsx';
import { AttentionList } from './AttentionList.tsx';
import { FigureBand, type Figure } from './FigureBand.tsx';
import { HealthSummary } from './HealthSummary.tsx';
import { Placeholder } from './Placeholder.tsx';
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

/** The system's own figures, one placeholder cell on the tracks of the band above. */
const SYSTEM_PLACEHOLDERS: readonly Figure[] = [{ key: 'system-0', label: '\u00a0', value: null, state: 'exact' }];

/**
 * The Overview while it first loads: each region of the page at its final size, so nothing shifts when the figures
 * arrive. Every region loads in one form, bars where its lines will be, never a spinner beside a placeholder.
 */
export function OverviewSkeleton({ systemName }: Readonly<{ systemName?: string }>) {
  return (
    <div className={classes.root}>
      <HealthSummary verdict="" tone="neutral" facts={[]} notes={[]} loading />
      <AttentionList rows={[]} complete notes={[]} loading />
      <Section title="Key figures">
        <FigureBand label="Key figures" figures={PLACEHOLDERS} loading />
      </Section>
      <Section title={`${systemName ?? 'System'} figures`}>
        <FigureBand
          label={`${systemName ?? 'System'} figures`}
          figures={SYSTEM_PLACEHOLDERS}
          alignWith={PLACEHOLDERS}
          loading
        />
      </Section>
      <div className={classes.columns}>
        <ActivityList rows={[]} notes={[]} links={[]} loading />
        <Section title="Nodes">
          <Placeholder label="Loading the cluster's overview" rows={5} />
        </Section>
      </div>
    </div>
  );
}
