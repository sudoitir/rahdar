import { LoadingState } from '../../ui/LoadingState.tsx';
import classes from './Overview.module.css';

/**
 * The Dashboard while it first loads: one frame of the height of a healthy estate (the opening line, a few clusters, the
 * two charts and the lists), so what replaces it moves little. It is also the fallback while the page's code loads.
 */
export function OverviewSkeleton() {
  return (
    <div className={classes.page}>
      <LoadingState label="Loading the estate" blockSize="calc(2rem + 6 * var(--as-list-row-h) + 13rem + 22rem)" />
    </div>
  );
}
