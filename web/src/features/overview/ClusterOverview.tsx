import { useEffect, useMemo, useState, type ReactNode } from 'react';
import { Button } from '@mantine/core';
import { Link, useParams } from '@tanstack/react-router';

import { useClusterFiring, useClusterHour, useLaneHealth, useNodePairs } from '../../kernel/lanes/api.ts';
import { Calm, Cause, Gaps } from '../../kernel/lanes/Cause.tsx';
import { happeningsOf } from '../../kernel/lanes/happenings.ts';
import { Happenings, HappeningsHead } from '../../kernel/lanes/Happenings.tsx';
import { LaneListHead, LaneRow } from '../../kernel/lanes/LaneRow.tsx';
import rowClasses from '../../kernel/lanes/LaneRows.module.css';
import { clockOf, count, floorEnd, rate, readingOf, signOf } from '../../kernel/lanes/readings.ts';
import { Signed } from '../../kernel/lanes/Signed.tsx';
import { TroubleNotes } from '../../kernel/lanes/TroubleRows.tsx';
import {
  causeOf,
  ranked,
  silenceBegan,
  troubleOf,
  unwellOf,
  type Candidate,
  type SilentNode,
  type Trouble,
} from '../../kernel/lanes/trouble.ts';
import { formatCount } from '../../kernel/metrics/axis.ts';
import { TimeChart } from '../../kernel/metrics/TimeChart.tsx';
import { useTitleParts } from '../../kernel/shell/pageTitle.ts';
import { clockLabel } from '../../kernel/time/time.ts';
import { useDisplayZone } from '../../kernel/time/timezone.ts';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { followInApp } from '../../ui/inAppNavigation.ts';
import { LoadingState } from '../../ui/LoadingState.tsx';
import { Notice } from '../../ui/Notice.tsx';
import type { Figure } from '../../ui/overview/FigureBand.tsx';
import { overviewHref, type OverviewLink } from '../../ui/overview/links.ts';
import { OverviewAnchor } from '../../ui/overview/OverviewLink.tsx';
import { Page } from '../../ui/Page.tsx';
import { PageHeader } from '../../ui/PageHeader.tsx';
import { useClusterOverview, useNodeBacklogs, type ClusterOverviewView } from './api.ts';
import { ClusterRoad } from './ClusterRoad.tsx';
import classes from './ClusterOverview.module.css';
import { namedAsPaired } from './nodeNames.ts';
import { candidatesOf, gapsOf, placeAt, troubledOf, uncovered } from './overviewTrouble.ts';
import { activityLinks, clusterLink, sharedFigures, sourceNotes, systemFigures } from './words.ts';

/** A next step of the error state: a button that is a link, so a modified click opens a new tab. */
function ActionLink({ link }: Readonly<{ link: OverviewLink }>) {
  const href = overviewHref(link);
  return (
    <Button component="a" href={href} variant="default" size="xs" onClick={(event) => followInApp(event, href)}>
      {link.label}
    </Button>
  );
}

/** The figures the page says elsewhere: over the lane, on the lines of its nodes, or in the list of what needs the operator. */
const SAID = new Set(['nodes', 'backlog', 'rate', 'firing-alerts', 'serving']);

function figureWords(f: Figure): ReactNode {
  if (f.value !== null) return <Signed sign={signOf({ partial: f.atLeast })}>{f.value}</Signed>;
  if (f.state === 'withheld') return 'Withheld';
  return f.state === 'not-reported' ? 'Not reported' : 'Unavailable';
}

/** The figures beside the lane's own three, on one quiet line; a figure that says nothing is wrong by being 0 is left out. */
function QuietFigures({ overview }: Readonly<{ overview: ClusterOverviewView }>) {
  const figures = [
    ...sharedFigures(overview).filter((f) => {
      if (SAID.has(f.key)) return false;
      if (f.key !== 'dead-letters') return true;
      // Dead letters are news when there are some.
      return f.state !== 'not-reported' && f.value !== '0';
    }),
    ...systemFigures(overview).filter((f) => !SAID.has(f.key) && f.value !== '0'),
  ];
  return (
    <dl className={classes.quiet}>
      {figures.map((f) => (
        <div key={f.key}>
          <dd title={f.value === null ? (f.reason ?? undefined) : undefined}>{figureWords(f)}</dd>
          <dt>{f.label.toLowerCase()}</dt>
        </div>
      ))}
    </dl>
  );
}

const ADDED = 'openbroker.enqueued';
const TAKEN = 'openbroker.acknowledged';
const WAITING = 'openbroker.backlog';

/** The cluster's last hour: what came in and went out, or, where the system reports no rates, what waited. */
function LastHour({
  overview,
  height,
  silent,
}: Readonly<{ overview: ClusterOverviewView; height: number; silent: SilentNode | undefined }>) {
  const { clusterId, figures } = overview;
  const { state, reason } = figures.arriving;
  const rates = state !== 'NOT_REPORTED' || figures.leaving.state !== 'NOT_REPORTED';
  const refused = state === 'RESTRICTED';
  const hour = useClusterHour(clusterId, rates ? [ADDED, TAKEN] : [WAITING], !refused);
  const { data } = hour;
  // Room is kept for a chart that will come, and none for one that has nothing to draw.
  const sampled = rates
    ? figures.rate.points.length > 0
    : figures.shared.some((f) => f.key === 'backlog' && f.value != null);
  const at = silent?.since ? Date.parse(silent.since) : null;
  let body;
  if (refused) body = <p className={classes.dim}>{reason}</p>;
  else if (data) {
    const partial = figures.arriving.atLeast || figures.leaving.atLeast;
    const [arriving, leaving] = [data.values[ADDED] ?? [], data.values[TAKEN] ?? []];
    body = (
      <TimeChart
        label={rates ? 'Messages in and out a second, last hour' : 'Messages waiting, last hour'}
        height={height}
        times={data.times}
        format={rates ? rate : formatCount}
        fromZero
        between={rates}
        mark={
          at !== null && at >= data.times[0]
            ? { at, label: `${silent!.name} ${silenceBegan(silent!.sinceKind)}` }
            : undefined
        }
        series={
          rates
            ? [
                { key: 'in', label: 'In', values: arriving, end: floorEnd(arriving, partial), weight: 'quiet' },
                { key: 'out', label: 'Out', values: leaving, end: floorEnd(leaving, partial), weight: 'strong' },
              ]
            : [{ key: 'waiting', label: '', values: data.values[WAITING] ?? [], weight: 'strong' }]
        }
      />
    );
  } else if (hour.isError) body = <ErrorState error={hour.error} onRetry={() => void hour.refetch()} />;
  else body = <div style={{ blockSize: sampled ? height : undefined }} aria-busy />;
  return (
    <section aria-labelledby="overview-hour">
      <h2 id="overview-hour">{rates ? 'Messages a second' : 'Messages waiting'}</h2>
      {body}
    </section>
  );
}

/** How many of the largest backlogs the page lists. */
const LISTED = 14;
/** How many lines of what happened the page has room for, and the chart above a full list of them. */
const HAPPENED = 7;
const CHART = 180;
/** How many lines of trouble stand beside the lane; past them the alerts and the health have their own pages. */
const NOTED = 6;

/** The largest backlogs that nothing above has said, each with its lane. */
function Backlogs({
  clusterId,
  candidates,
  troubles,
  listing,
  whole,
}: Readonly<{
  clusterId: string;
  candidates: readonly Candidate[];
  troubles: Trouble[];
  listing: ReturnType<typeof useNodeBacklogs>;
  /** Whether every node answered and every backlog was read, so that an empty list is an answer. */
  whole: boolean;
}>) {
  const said = new Set(troubles.map((t) => t.key));
  const waiting = candidates.filter((s) => s.stand.waiting !== 0 && !said.has(`${clusterId}:${s.id}`));
  const shown = waiting.slice(0, LISTED);
  const left = Math.max(0, waiting.length - shown.length);
  let empty;
  if (listing.isError) {
    empty = <ErrorState error={listing.error} onRetry={() => void listing.refetch()} />;
  } else if (shown.length === 0 && !listing.isPending) {
    empty = <p className={classes.dim}>{whole ? 'Nothing else waits.' : 'Nothing else is known to wait.'}</p>;
  }
  return (
    <section aria-labelledby="overview-waiting">
      <div className={rowClasses.rows} data-form="lanes">
        <LaneListHead
          title={<h2 id="overview-waiting">{troubles.some((t) => t.lane) ? 'Also waiting' : 'Largest backlogs'}</h2>}
          rows={shown.length > 0 || listing.isPending}
        />
      </div>
      <ul className={rowClasses.rows} data-form="lanes">
        {shown.map(({ id, name, destination, estimate, stand }) => (
          <LaneRow
            key={id}
            name={name}
            beside={destination && `on ${destination}`}
            to={`/clusters/${clusterId}/subscriptions`}
            search={{ subscription: id }}
            reading={readingOf(stand, 'quiet')}
            sign={signOf({ estimate })}
            clock={stand.verdict === undefined ? undefined : clockOf(stand)}
          />
        ))}
      </ul>
      {empty}
      {left > 0 ? (
        <p className={classes.more}>
          <Link to={`/clusters/${clusterId}/subscriptions`} search={{ sort: '-depth' } as never}>
            {/* The listing holds the largest of them; how many more wait past it is not known. */}
            {count(left)}
            {listing.data?.hasNext ? '+' : ''} more
          </Link>
        </p>
      ) : null}
    </section>
  );
}

/** What needs the operator besides the cause. */
function NeedsYou({ clusterId, items }: Readonly<{ clusterId: string; items: Trouble[] }>) {
  const left = items.length - NOTED;
  return (
    <section aria-label="Needs you">
      <TroubleNotes items={left > 1 ? items.slice(0, NOTED) : items} />
      {left > 1 ? (
        <p className={classes.more}>
          <Link to={`/clusters/${clusterId}/alerts`}>{count(left)} more</Link>
        </p>
      ) : null}
    </section>
  );
}

/** What the page takes while it loads. */
const BLOCK = '48rem';

/** How long the page waits for the lists that change its first lines before it draws without them, ms. */
const PATIENCE = 1_500;

/** True from the moment nothing loads, or patience ran out: the page is drawn once and does not move under the reader. */
function useDrawnOnce(loading: boolean): boolean {
  const [ready, setReady] = useState(!loading);
  useEffect(() => {
    if (ready) return undefined;
    const timer = setTimeout(() => setReady(true), loading ? PATIENCE : 0);
    return () => clearTimeout(timer);
  }, [loading, ready]);
  return ready || !loading;
}

function Loaded({ overview: read, name }: Readonly<{ overview: ClusterOverviewView; name: string }>) {
  const { clusterId, health, activity, attention, figures } = read;
  const judged = useLaneHealth(clusterId);
  const listing = useNodeBacklogs(clusterId);
  const alertsOff = figures.shared.some((f) => f.key === 'firing-alerts' && f.accuracy === 'NOT_REPORTED');
  const firing = useClusterFiring(clusterId, !alertsOff);
  const alerts = firing.data?.data ?? [];
  const topology = useNodePairs(clusterId);
  const pairs = topology.data?.nodes ?? [];
  const overview = { ...read, nodes: namedAsPaired(read.nodes, pairs) };
  const rows = listing.data?.data;
  const candidates = useMemo(() => candidatesOf(rows ?? [], judged.data?.data ?? []), [rows, judged.data]);
  const drawn = useDrawnOnce(judged.isLoading || listing.isLoading || firing.isLoading || topology.isLoading);
  if (!drawn) return <LoadingState label="Loading the cluster's overview" blockSize={BLOCK} />;
  const cluster = troubledOf(overview, name, candidates, pairs);
  const named = troubleOf([cluster], alerts);
  const troubles = ranked([...named, ...uncovered(overview, named)]);
  const cause = causeOf(troubles);
  const rest = troubles.filter((t) => t !== cause);
  const { answered, total } = health.nodes;
  const backlog = figures.shared.find((f) => f.key === 'backlog');
  // Read from some nodes, or without a subscription whose backlog nobody knows, a total is a floor; otherwise the
  // system's own estimate.
  const floor = answered < total || candidates.some((c) => c.stand.waiting === null);
  // Refused to this account, which the page says as that and not as a failure.
  const alertsWithheld = attention.sources.some((s) => s.id === 'alerts' && s.state === 'WITHHELD');
  const incomplete = attention.state !== 'OK' || firing.isError;
  const unwell =
    unwellOf(cluster) ??
    (incomplete ? { words: `What needs attention on ${name} is not all known`, tone: 'warning' as const } : undefined);
  const silent = health.silentNodes[0];
  const happened = happeningsOf({
    alerts,
    clusters: [cluster],
    changes: activity.items
      .filter((i) => i.kind !== 'ALERT_FIRED' || firing.isError)
      .map((i) => ({
        id: i.id,
        at: i.at,
        kind: i.kind === 'CHANGE' ? ('change' as const) : ('event' as const),
        action: i.action,
        subject: i.target,
        words: i.words,
        actor: i.actor,
        outcome: i.outcome,
        ...placeAt(clusterId, i.path ?? 'events'),
      })),
  }).slice(0, HAPPENED);
  const settings = health.action?.key === 'CONNECTION_SETTINGS' ? health.action : undefined;
  return (
    <>
      <div>
        {cause ? (
          <Cause trouble={cause} />
        ) : (
          <Calm unwell={unwell} beside={`${answered} of ${total} nodes answer, read at ${clockLabel(overview.asOf)}`}>
            {`${name} is healthy.`}
          </Calm>
        )}
        <Gaps
          said={gapsOf(overview, candidates, {
            listing: listing.isError,
            health: judged.isError,
            alerts: firing.isError && !alertsWithheld,
            pairs: topology.isError,
          })}
        >
          {settings ? <OverviewAnchor link={clusterLink(clusterId, settings.label, settings.path)} /> : null}
        </Gaps>
      </div>
      <div className={classes.lead} data-alone={rest.length === 0 || undefined}>
        <div>
          <ClusterRoad
            clusterId={clusterId}
            pairs={pairs}
            nodes={overview.nodes}
            silentNodes={health.silentNodes}
            subscriptions={rows ?? []}
            some={listing.data?.hasNext}
            worst={troubles.find((t) => t.lane?.waiting)}
            arriving={figures.arriving.perSecond ?? null}
            leaving={figures.leaving.perSecond ?? null}
            without={figures.arriving.state === 'NOT_REPORTED' ? undefined : 'Rates unknown'}
            rateSign={signOf({ partial: figures.arriving.atLeast || figures.leaving.atLeast })}
            sign={signOf({ partial: backlog?.atLeast && floor, estimate: backlog?.accuracy === 'ESTIMATE' })}
            waiting={backlog?.value ?? null}
            waitingWord={answered < total ? `waiting, from ${answered} of ${total} nodes` : 'waiting'}
          />
          <QuietFigures overview={overview} />
        </div>
        {rest.length > 0 ? <NeedsYou clusterId={clusterId} items={rest} /> : null}
      </div>
      <div className={classes.columns}>
        <Backlogs
          clusterId={clusterId}
          candidates={candidates}
          troubles={troubles}
          listing={listing}
          // A cluster nobody has read yet lists nothing either.
          whole={answered === total && backlog?.value != null}
        />
        <div className={classes.side}>
          <LastHour
            overview={overview}
            // The column ends with the list beside it: what the shorter history leaves, the chart takes.
            height={CHART + (HAPPENED - happened.length) * 32}
            silent={silent}
          />
          <section aria-labelledby="overview-happened">
            <HappeningsHead id="overview-happened" />
            {activity.state === 'OK' ? null : <p className={classes.dim}>{sourceNotes(activity.sources).join(' ')}</p>}
            <Happenings items={happened} complete={activity.state === 'OK'} />
            <p className={classes.more}>
              {activityLinks(clusterId, activity.sources).map((link) => (
                <OverviewAnchor key={link.to} link={link} />
              ))}
            </p>
          </section>
        </div>
      </div>
    </>
  );
}

/**
 * A cluster's own address: is it all right, what needs the operator first, how much is moving, what just happened,
 * which node. It refreshes in place every 15 s and on focus; a refresh that fails keeps what was read and says so.
 */
export function ClusterOverview() {
  const { clusterId } = useParams({ strict: false }) as { clusterId: string };
  // Times in the page are shown in the display zone, and repainted when it changes.
  useDisplayZone();
  const query = useClusterOverview(clusterId);
  const { cluster } = useTitleParts();
  const { data, error, isPending, isError, errorUpdatedAt, refetch, isFetching } = query;

  if (isPending) {
    return (
      <Page>
        <PageHeader title="Overview" />
        <LoadingState label="Loading the cluster's overview" blockSize={BLOCK} />
      </Page>
    );
  }
  if (isError && !data) {
    return (
      <Page>
        <PageHeader title="Overview" />
        <ErrorState
          error={error}
          onRetry={() => void refetch()}
          retryVariant="filled"
          next="The cluster's overview could not be read. Topology and Alerts read the cluster on their own, so they may still answer."
          actions={
            <>
              <ActionLink link={clusterLink(clusterId, 'Open Topology', 'topology')} />
              <ActionLink link={clusterLink(clusterId, 'Open Alerts', 'alerts')} />
            </>
          }
        />
      </Page>
    );
  }
  if (!data) return null;
  return (
    <Page>
      <PageHeader title="Overview" />
      {isError ? (
        <Notice
          tone="warning"
          title="Not current"
          action={
            <Button variant="default" size="xs" loading={isFetching} onClick={() => void refetch()}>
              Retry
            </Button>
          }
        >
          The overview could not be refreshed at {clockLabel(errorUpdatedAt)}. It shows what was read at{' '}
          {clockLabel(data.asOf)}.
        </Notice>
      ) : null}
      <Loaded overview={data} name={cluster ?? data.system.name} />
    </Page>
  );
}
