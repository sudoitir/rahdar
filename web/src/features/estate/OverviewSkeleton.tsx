import { VisuallyHidden } from '@mantine/core';

import { CHART_HEIGHT } from '../../kernel/metrics/ChartPanel.tsx';
import classes from './Overview.module.css';

/** A block of the page's final size, so what replaces it moves nothing. */
function Block({ size }: Readonly<{ size: string }>) {
  return <div className={classes.block} style={{ blockSize: size }} aria-hidden="true" />;
}

const ROWS = (n: number) => `calc(${n} * var(--as-row-h))`;

/**
 * The Dashboard while it first loads, at the geometry it will have: the toolbar, three finding rows, seven tiles,
 * the two charts, two rows of clusters and the lists. It is also the fallback while the page's code loads.
 */
export function OverviewSkeleton() {
  return (
    <div className={classes.page} aria-busy="true">
      <VisuallyHidden role="status">Loading the estate</VisuallyHidden>
      <div className={classes.skeleton}>
        <Block size="2.25rem" />
        <Block size={`calc(6.5rem + ${ROWS(3)})`} />
        <Block size="8.5rem" />
        <div className={classes.bottom}>
          <Block size={`calc(${CHART_HEIGHT} + 7rem)`} />
          <Block size={`calc(${CHART_HEIGHT} + 7rem)`} />
        </div>
        <Block size="14rem" />
        <div className={classes.bottom}>
          <Block size={`calc(3rem + ${ROWS(4)})`} />
          <Block size={`calc(3rem + ${ROWS(4)})`} />
          <Block size={`calc(3rem + ${ROWS(4)})`} />
        </div>
      </div>
    </div>
  );
}
