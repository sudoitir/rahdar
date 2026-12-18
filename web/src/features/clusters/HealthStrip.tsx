import type { GraphStripItem, TopologyGraph } from './api.ts';
import { NOT_REPORTED, toneBadge, toneWords, unitWords } from './graphFacts.ts';
import { StatusBadge } from '../../ui/StatusBadge.tsx';
import classes from './HealthStrip.module.css';

function itemWords(item: GraphStripItem): string {
  if (item.value === null || item.value === undefined) return NOT_REPORTED;
  return `${item.atLeast ? 'at least ' : ''}${unitWords(item.unit ?? 'count', item.value)}`;
}

/**
 * The cluster's verdict in one line of words: how many nodes answered of how many are known, and the counts
 * under it. A figure that is a floor says "at least", one the system did not report says so and why. Colour only
 * emphasises what is wrong; a healthy cluster reads as plain words.
 */
export function HealthStrip({ strip }: Readonly<{ strip: TopologyGraph['strip'] }>) {
  const short = strip.answered < strip.total;
  return (
    <section className={classes.strip} aria-label="Cluster health">
      <StatusBadge tone={toneBadge(strip.tone)}>{toneWords(strip.tone)}</StatusBadge>
      <span className={classes.answered} data-short={short || undefined} data-tone={strip.tone}>
        {strip.answered} of {strip.total} {strip.total === 1 ? 'node' : 'nodes'} answered
      </span>
      <ul className={classes.items}>
        {strip.items.map((item) => (
          <li key={item.key} className={classes.item} data-tone={item.tone}>
            <span className={classes.label}>{item.label}</span>
            <span className={classes.value}>{itemWords(item)}</span>
            {item.reason ? <span className={classes.reason}>({item.reason})</span> : null}
          </li>
        ))}
      </ul>
    </section>
  );
}
