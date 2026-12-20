import { Link } from '@tanstack/react-router';

import { formatInZone } from '../../kernel/metrics/axis.ts';
import linkClasses from '../../ui/InlineLink.module.css';
import { StatusBadge } from '../../ui/StatusBadge.tsx';
import type { EstateClusterRow } from './api.ts';
import { severityOf, type AttentionRowData } from './attentionVerdict.ts';
import { ageOf, attentionBadgeOf, causeLine, type Cluster } from './clusterState.ts';
import classes from './Clusters.module.css';
import { Disclosure } from './Disclosure.tsx';
import { count, measureWords } from './figures.ts';
import { RateSparkline } from './RateSparkline.tsx';
import { Reasoned } from './Reasoned.tsx';

/** When the finding on a cluster began, in words: an exact start, or the time this server first saw it. */
function sinceWords(item: AttentionRowData | undefined): string | null {
  if (!item?.since) return item ? 'Since unknown' : null;
  const at = Date.parse(item.since);
  if (Number.isNaN(at)) return 'Since unknown';
  const time = formatInZone(at, 'HH:mm');
  if (item.kind === 'ALERT') return `Firing since ${time}`;
  return item.sinceKind === 'FIRST_SEEN' ? `Seen since ${time}` : `Since ${time}`;
}

function Fact({ label, children }: Readonly<{ label: string; children: React.ReactNode }>) {
  return (
    <div className={classes.fact}>
      <dt>{label}</dt>
      <dd>{children}</dd>
    </div>
  );
}

/** A figure that is a measure: the number, with the reason it is an estimate or missing a word away. */
function MeasureFact({ m }: Readonly<{ m: EstateClusterRow['backlog'] }>) {
  const words = measureWords(m);
  return words.note ? <Reasoned words={words.text} reason={words.note} /> : <span>{words.text}</span>;
}

function alertsFact(c: EstateClusterRow, alertingEnabled: boolean) {
  if (!alertingEnabled) return <Reasoned words="Off" reason="Alerting is turned off in this installation." />;
  if (c.firingAlerts == null) {
    return <Reasoned words="Withheld" reason="Reading a cluster’s alerts needs the alert:read permission on it." />;
  }
  return c.firingAlerts > 0 ? `${count(c.firingAlerts)} firing` : '0';
}

function deadLettersFact(c: EstateClusterRow) {
  const { state, reason, count: n } = c.deadLetters;
  if (state === 'NOT_APPLICABLE') return <Reasoned words="Not applicable" reason={reason} />;
  if (state === 'UNAVAILABLE') return <Reasoned words="Unavailable" reason={reason} />;
  return reason ? <Reasoned words={count(n ?? 0)} reason={reason} /> : count(n ?? 0);
}

function freshnessWords(c: EstateClusterRow, now: number) {
  if (c.freshness.state === 'LIVE') return 'Live';
  if (c.freshness.state === 'STALE') return `Figures ${ageOf(c, now) ?? 'of unknown age'} old`;
  return <Reasoned words="Unavailable" reason={c.freshness.reason} />;
}

/**
 * A cluster that needs attention, in full: why, since when, and every figure the Dashboard reads about it. A figure
 * that could not be read says so; a cluster whose figures are stale says that beside its health and never wears a bare
 * "OK". The rule on its start edge is colour only; the badge and the cause carry the meaning in words.
 */
export function ClusterCard({
  cluster: c,
  environmentName,
  now,
  alertingEnabled,
  finding,
  stalled,
}: Readonly<{
  cluster: Cluster;
  environmentName?: string;
  now: number;
  alertingEnabled: boolean;
  finding?: AttentionRowData;
  /** The names of its stalled subscriptions, for the cause line. */
  stalled?: readonly string[];
}>) {
  const badge = attentionBadgeOf(c, now, finding ? severityOf(finding) : undefined);
  const tone = badge.tone;
  const since = sinceWords(finding);
  const more = c.healthNotes.length > 1 ? c.healthNotes.slice(1) : [];
  const moreCount = more.length + c.healthNotesTruncated;
  const stale = c.freshness.state === 'STALE' && c.health === 'OK' && c.reachability === 'REACHABLE';
  return (
    <li className={classes.card} data-tone={tone}>
      <div className={classes.cardHead}>
        <span className={classes.nameLine}>
          <Link to={`/clusters/${c.id}`} className={linkClasses.link}>
            {c.name}
          </Link>
          {environmentName ? <span className={classes.dim}>{environmentName}</span> : null}
        </span>
        <StatusBadge tone={tone}>{badge.word}</StatusBadge>
      </div>
      <p className={classes.cause}>{causeLine(c, now, stalled)}</p>
      {stale ? <p className={classes.dim}>Health when last read: Healthy</p> : null}
      {since ? <p className={classes.dim}>{since}</p> : null}
      {moreCount > 0 ? (
        <Disclosure
          label={`${moreCount} more ${moreCount === 1 ? 'cause' : 'causes'}`}
          openLabel="Hide the other causes"
        >
          <ul className={classes.more}>
            {more.map((n) => (
              <li key={n}>{n}</li>
            ))}
            {c.healthNotesTruncated > 0 ? <li>and {c.healthNotesTruncated} more</li> : null}
          </ul>
        </Disclosure>
      ) : null}
      <dl className={classes.facts}>
        <Fact label="Nodes">
          {c.nodes.reachable} of {c.nodes.total}
        </Fact>
        <Fact label="Backlog">
          <MeasureFact m={c.backlog} />
        </Fact>
        <Fact label="In flight">
          <MeasureFact m={c.inFlight} />
        </Fact>
        <Fact label="Consumers">{c.consumers == null ? 'Unavailable' : count(c.consumers)}</Fact>
        <Fact label="Dead letters">{deadLettersFact(c)}</Fact>
        <Fact label="Alerts">{alertsFact(c, alertingEnabled)}</Fact>
      </dl>
      <div className={classes.cardFoot}>
        <RateSparkline rate={c.rate} />
        <span className={classes.dim}>{freshnessWords(c, now)}</span>
      </div>
    </li>
  );
}
