import type { ReactNode } from 'react';
import { Button } from '@mantine/core';
import { Link } from '@tanstack/react-router';

import { ResourceActions } from '../../kernel/actions/ResourceActions.tsx';
import { subscriptionRef, virtualHostOf } from '../../kernel/api/resourceId.ts';
import { useSubscriptionHour, type FiringAlert } from '../../kernel/lanes/api.ts';
import { LaneFigures } from '../../kernel/lanes/LaneFigures.tsx';
import { count, laneWords, rate, signOf, type SubscriptionHealth } from '../../kernel/lanes/readings.ts';
import { formatCount } from '../../kernel/metrics/axis.ts';
import { useChartMoments } from '../../kernel/metrics/useChartMoments.ts';
import { TimeChart } from '../../kernel/metrics/TimeChart.tsx';
import { clockLabel, serverNow } from '../../kernel/time/time.ts';
import { DetailHead } from '../../ui/DetailHead.tsx';
import { LaneAxis, WideLane } from '../../ui/lane/Lane.tsx';
import { NodeGlyph } from '../../ui/lane/NodeGlyph.tsx';
import { destinationOf, routingTypeOf, type SubscriptionView } from './api.ts';
import { PaneMenu } from './PaneMenu.tsx';
import type { Standing } from './standing.ts';
import { markWords } from './quietMark.ts';
import { OwnerCell } from './laneCells.tsx';
import classes from './SubscriptionPane.module.css';

const ROAD = 40;

/** "Queue, anycast, durable": what the subscription is, in the broker's own words. */
const kindWords = (s: SubscriptionView) =>
  [s.kindLabel.singular, routingTypeOf(s).toLowerCase(), s.durable ? 'durable' : 'not durable']
    .filter(Boolean)
    .join(', ');

/** The last hour of what waits, ending on the figure the pane leads with. */
function Hour({ clusterId, subscription: s }: Readonly<{ clusterId: string; subscription: SubscriptionView }>) {
  const hour = useSubscriptionHour(clusterId, s.id);
  const [first, last] = [hour?.times[0] ?? 0, hour?.times.at(-1) ?? 0];
  const moments = useChartMoments({
    clusters: [clusterId],
    subscription: s.name,
    from: new Date(first).toISOString(),
    to: new Date(last).toISOString(),
    live: true,
    enabled: hour !== undefined,
  });
  if (!hour) return null;
  const now = s.backlog.value;
  const live = now != null;
  return (
    <section aria-label="Waiting, last hour" className={classes.hour}>
      <h3>Last hour</h3>
      <TimeChart
        label={`Messages waiting in ${s.name}, last hour`}
        height={128}
        moments={moments}
        times={live ? [...hour.times, serverNow()] : hour.times}
        format={formatCount}
        fromZero
        series={[
          {
            key: 'waiting',
            label: '',
            values: live ? [...hour.values, now] : hour.values,
            end: live ? count(now) : undefined,
            weight: 'strong',
          },
        ]}
      />
    </section>
  );
}

/** The open subscription beside the list: its lane, large, its last hour, then where its messages lie, node by node. */
export function SubscriptionPane({
  clusterId,
  subscription: s,
  health,
  standing: { reading, clock },
  alerts,
  members,
  onHold,
  onMore,
  onClose,
}: Readonly<{
  clusterId: string;
  subscription: SubscriptionView;
  health: SubscriptionHealth | undefined;
  standing: Standing;
  /** The alerts firing on it. */
  alerts: readonly FiringAlert[];
  /** Its consumers are the members of a group. */
  members: boolean;
  /** Its menu opened or closed: while it is open the pane stays on this subscription. */
  onHold: (held: boolean) => void;
  /** Opens its configuration and history. */
  onMore: () => void;
  onClose: () => void;
}>) {
  const destination = destinationOf(s);
  const consumers = members ? 'Members' : 'Consumers';
  const vhost = s.kind.startsWith('rabbitmq.') ? virtualHostOf(s.id) : undefined;
  // A system read as a whole files it under one node, which is not where it is.
  const byNode = !s.clusterWide && s.perNode.length > 0;
  const facts: [string, ReactNode][] = [
    // The table of the nodes counts them already.
    ...(byNode ? [] : ([[consumers, count(s.totalConsumerCount)]] as [string, ReactNode][])),
    ...(!byNode && s.totalDeliveringCount > 0
      ? ([['In flight', count(s.totalDeliveringCount)]] as [string, ReactNode][])
      : []),
    ...(health?.ackRatePerConsumer && reading.leaving != null
      ? ([['Out for each', `${rate(health.ackRatePerConsumer)} /s`]] as [string, ReactNode][])
      : []),
    ...(s.totalScheduledCount > 0 ? ([['Scheduled', count(s.totalScheduledCount)]] as [string, ReactNode][]) : []),
    ...(vhost === undefined ? [] : ([['Virtual host', vhost]] as [string, ReactNode][])),
    // A queue of its own name says nothing by it, and one bound to nothing says so.
    ...(vhost !== undefined || destination === s.name
      ? []
      : ([['Destination', destination || 'None']] as [string, ReactNode][])),
    ['Owner', <OwnerCell key="owner" team={s.ownerTeam} />],
    ['Type', kindWords(s)],
    ...(s.quietMark
      ? ([
          [
            members ? 'No members' : 'No consumers',
            <span key="mark">
              {markWords(s.quietMark)}
              <span className={classes.by}>
                {s.quietMark.note ? `${s.quietMark.note}, ` : ''}set by {s.quietMark.by}
              </span>
            </span>,
          ],
        ] as [string, ReactNode][])
      : []),
  ];
  return (
    <>
      <DetailHead
        title={s.name}
        closeLabel={`Close ${s.name}`}
        onClose={onClose}
        actions={
          <>
            <Button
              size="xs"
              variant="default"
              component={Link}
              to={`/clusters/${clusterId}/subscriptions/${encodeURIComponent(subscriptionRef(s))}/messages`}
            >
              Browse messages
            </Button>
            <Button size="xs" variant="default" onClick={onMore}>
              Details
            </Button>
            <PaneMenu name={s.name} onHold={onHold}>
              <ResourceActions
                kind="subscription"
                clusterId={clusterId}
                target={{ id: s.id, kind: s.kind, name: s.name, destination: s.destination, snapshot: s }}
              />
            </PaneMenu>
          </>
        }
      />
      <div className={classes.lane}>
        <LaneFigures
          size="beside"
          arriving={reading.arriving}
          leaving={reading.leaving}
          sign={signOf({ estimate: s.backlog.accuracy === 'ESTIMATE' })}
          waiting={s.backlog.value == null ? 'Unavailable' : count(s.backlog.value)}
        />
        <WideLane height={40} road={ROAD} reading={reading} label={laneWords(reading)} />
        <LaneAxis road={ROAD} />
        <p className={classes.state} data-tone={reading.tone}>
          {clock.words}
        </p>
        {alerts.map((a) => (
          <p key={a.seq} className={classes.alert}>
            Alert since {clockLabel(a.startedAt).slice(0, 5)}: {a.ruleName}
          </p>
        ))}
      </div>
      <Hour clusterId={clusterId} subscription={s} />
      {byNode ? (
        <table className={classes.nodes} aria-label="Nodes">
          <thead>
            <tr>
              <th scope="col">{consumers}</th>
              <th scope="col">In flight</th>
              <th scope="col">Waiting</th>
            </tr>
          </thead>
          {/* A node's name has a line to itself, so neither it nor a count is cut in the narrowest pane. */}
          {s.perNode.map((n) => (
            <tbody key={n.nodeId}>
              <tr>
                <th scope="rowgroup" colSpan={3}>
                  <span>
                    <NodeGlyph state={n.stale ? 'silent' : 'serving'} />
                    {n.nodeName}
                    {n.stale ? <em>old figures</em> : null}
                  </span>
                </th>
              </tr>
              <tr>
                <td>{count(n.consumerCount)}</td>
                <td>{count(n.deliveringCount)}</td>
                <td>{n.messageCount == null ? 'Unknown' : count(n.messageCount)}</td>
              </tr>
            </tbody>
          ))}
        </table>
      ) : null}
      <dl className={classes.facts}>
        {facts.map(([term, words]) => (
          <div key={term}>
            <dt>{term}</dt>
            <dd>{words}</dd>
          </div>
        ))}
      </dl>
    </>
  );
}
