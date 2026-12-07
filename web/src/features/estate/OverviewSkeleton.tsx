import { CHART_HEIGHT } from '../../kernel/metrics/ChartPanel.tsx';
import { LoadingState } from '../../ui/LoadingState.tsx';
import classes from './Overview.module.css';

const ROWS = (n: number) => `calc(${n} * var(--as-row-h))`;

/**
 * The Dashboard while it first loads. The shared loading frame holds the page's final height (the toolbar,
 * three finding rows, seven tiles, the two charts, two rows of clusters and the lists), so what replaces it
 * moves nothing. It is also the fallback while the page's code loads.
 */
export function OverviewSkeleton() {
  const height = `calc(2.25rem + 6.5rem + ${ROWS(3)} + 8.5rem + ${CHART_HEIGHT} + 7rem + 14rem + 3rem + ${ROWS(4)})`;
  return (
    <div className={classes.page}>
      <LoadingState label="Loading the estate" blockSize={height} />
    </div>
  );
}
