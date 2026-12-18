import { VisuallyHidden } from '@mantine/core';

import styles from './TopologySkeleton.module.css';

/**
 * The place of the diagram while the topology loads: a strip for the health, a line for the legend, and three dashed
 * groups with two tiles each, so what arrives takes the place of something the same shape and nothing around it moves.
 * It appears after a short wait, so a read that finishes at once never flashes it. Never a bare spinner.
 */
export function TopologySkeleton() {
  return (
    <output className={styles.skeleton} aria-busy="true">
      <VisuallyHidden>Loading the topology</VisuallyHidden>
      <div className={styles.strip} />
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
