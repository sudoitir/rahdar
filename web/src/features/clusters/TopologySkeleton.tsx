import { VisuallyHidden } from '@mantine/core';

import { FigureBand, type Figure } from '../../ui/overview/FigureBand.tsx';
import { HealthSummary } from '../../ui/overview/HealthSummary.tsx';
import styles from './TopologySkeleton.module.css';

/** Three tiles whose labels hold their line, so the band keeps its height when the figures arrive. */
const PLACEHOLDERS: readonly Figure[] = [0, 1, 2].map((i) => ({
  key: `figure-${i}`,
  label: '\u00a0',
  value: null,
  state: 'exact' as const,
}));

/**
 * The place of the diagram while the topology loads: the loading forms of the health summary and the figures, a line for the legend, and three dashed
 * groups with two tiles each, so what arrives takes the place of something the same shape and nothing around it moves.
 * It appears after a short wait, so a read that finishes at once never flashes it. Never a bare spinner.
 */
export function TopologySkeleton() {
  return (
    <output className={styles.skeleton} aria-busy="true">
      <VisuallyHidden>Loading the topology</VisuallyHidden>
      <HealthSummary verdict="" tone="neutral" facts={[]} notes={[]} loading />
      <FigureBand label="Loading the figures" figures={PLACEHOLDERS} loading />
      <div className={styles.groups}>
        {[0, 1, 2].map((group) => (
          <div key={group} className={styles.group}>
            <div className={styles.tile} />
            <div className={styles.tile} />
          </div>
        ))}
      </div>
      <div className={styles.legend} />
    </output>
  );
}
