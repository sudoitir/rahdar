import { Link } from '@tanstack/react-router';

import type { NodePair } from '../../kernel/lanes/api.ts';
import { LaneFigures } from '../../kernel/lanes/LaneFigures.tsx';
import { count, laneWords } from '../../kernel/lanes/readings.ts';
import { Signed } from '../../kernel/lanes/Signed.tsx';
import type { SilentNode, Trouble } from '../../kernel/lanes/trouble.ts';
import { LaneAxis, WideLane, type LaneLoad, type LanePart } from '../../ui/lane/Lane.tsx';
import { NodeGlyph, type NodeState } from '../../ui/lane/NodeGlyph.tsx';
import type { OverviewNode, OverviewNodes, SubscriptionRow } from './api.ts';
import { nodeNamer } from './nodeNames.ts';
import classes from './ClusterRoad.module.css';

/** The road at both ends of the cluster's lane, as wide as the column of the nodes under it (ClusterRoad.module.css). */
const ROAD = 168;
/** How many subscriptions the pointer brings up of a node; the many small ones after them are one line. */
const NAMED = 6;

/** What waits on one node, by subscription, the largest first and the rest together. */
function holdsOf(nodeName: string, subscriptions: readonly SubscriptionRow[]): LaneLoad[] {
  const on = subscriptions
    .map((s) => ({
      key: s.id,
      name: s.name,
      waiting: s.perNode.find((n) => n.nodeName === nodeName)?.messageCount ?? 0,
    }))
    .filter((l) => l.waiting > 0)
    .sort((a, b) => b.waiting - a.waiting);
  const rest = on.slice(NAMED);
  if (rest.length < 2) return on;
  const others = { key: 'rest', name: `${rest.length} others`, waiting: sumOf(rest) };
  return [...on.slice(0, NAMED), others];
}

const sumOf = (loads: readonly LaneLoad[]) => loads.reduce((sum, l) => sum + l.waiting, 0);

/** Everything the lane of a node holds, for a reader who does not see it. */
const nodeWords = (node: string, total: number, holds: readonly LaneLoad[]) =>
  `${node}: ${count(total)} waiting. ${holds.map((l) => `${l.name} ${count(l.waiting)}`).join(', ')}`;

/** How many pairs the page draws; Topology has them all. */
const DRAWN = 8;

/** The nodes in their pairs: as Topology pairs them, or each alone while that is not known. */
function pairedOf(pairs: readonly NodePair[], nodes: OverviewNodes): { serving: string; standby: string[] }[] {
  if (pairs.length === 0) return nodes.items.map((n) => ({ serving: n.name, standby: [] }));
  return pairs.flatMap((pair) => {
    const names = pair.endpoints.map((e) => e.name);
    // A node that stopped answering keeps the role it had, so its word that it serves counts only while it answers. Two
    // that serve at once are a split brain: each has its own lane, and neither is called a standby.
    const live = pair.endpoints.filter((e) => e.active && !e.lastError).map((e) => e.name);
    const [first, ...others] = live.length > 0 ? live : names.slice(0, 1);
    return [
      { serving: first, standby: names.filter((n) => n !== first && !others.includes(n)) },
      ...others.map((serving) => ({ serving, standby: [] })),
    ];
  });
}

/**
 * The cluster as one lane, and under it, on the same scale, a lane for each node that serves: how much waits there, and
 * how much of it is the subscription in trouble. Every lane is drawn alone, so any two of them can be compared. Where the
 * system answers for the cluster as a whole, what waits is on no node in particular: the nodes stand on one line, without
 * lanes and amounts.
 */
export function ClusterRoad({
  clusterId,
  pairs,
  nodes,
  silentNodes,
  subscriptions,
  some = false,
  worst,
  arriving,
  leaving,
  without,
  waiting,
  sign,
  rateSign,
  waitingWord,
}: Readonly<{
  clusterId: string;
  pairs: readonly NodePair[];
  nodes: OverviewNodes;
  silentNodes: readonly SilentNode[];
  subscriptions: readonly SubscriptionRow[];
  /** Whether they are only the largest of the cluster's, so that what a node holds is at least their sum. */
  some?: boolean;
  /** The troubled subscription with the most waiting. */
  worst: Trouble | undefined;
  arriving: number | null;
  leaving: number | null;
  /** What stands in place of the rates when there is neither. */
  without?: string;
  waiting: number | null;
  sign?: string;
  /** Before both rates, when they leave a node out. */
  rateSign?: string;
  waitingWord: string;
}>) {
  const silent = new Set([
    ...silentNodes.map((n) => n.name),
    ...nodes.items.filter((n) => n.answered === false).map((n) => n.name),
  ]);
  const known = new Map(nodes.items.map((n) => [n.name, n]));
  const worstId = worst?.search?.subscription;
  const troubled = (names: string[]) =>
    names.some((n) => silent.has(n) || known.get(n)?.tone === 'DANGER' || known.get(n)?.tone === 'WARN');
  const paired = pairedOf(pairs, nodes);
  // Every node that is not well is drawn before the ones that are, when there is no room for all.
  const drawn =
    paired.length <= DRAWN
      ? paired
      : [...paired]
          .sort((a, b) => Number(troubled([b.serving, ...b.standby])) - Number(troubled([a.serving, ...a.standby])))
          .slice(0, DRAWN);
  const left = paired.length - drawn.length + (pairs.length === 0 ? nodes.truncated : 0);
  const written = nodeNamer([...paired.flatMap((p) => [p.serving, ...p.standby]), ...known.keys()]);
  const lanes = drawn.map((pair) => {
    const holds = nodes.clusterWide ? [] : holdsOf(pair.serving, subscriptions);
    return { ...pair, holds, total: sumOf(holds) };
  });
  // The cluster's lane names the subscription in trouble; under it the same colour is the same one, and has its figure.
  const partOf = (amount: number, name = ''): LanePart | undefined =>
    worst && { key: worst.key, name, waiting: amount, tone: worst.tone };
  const node = (name: string, otherwise: NodeState) => (
    <Node
      key={name}
      name={name}
      written={written(name)}
      clusterId={clusterId}
      known={known.get(name)}
      state={silent.has(name) ? 'silent' : otherwise}
    />
  );
  const reading = { waiting, arriving, leaving, exit: 'open' as const, tone: 'quiet' as const };
  return (
    <div className={classes.road}>
      <LaneFigures
        arriving={arriving}
        leaving={leaving}
        waiting={waiting === null ? 'Unavailable' : count(waiting)}
        sign={sign}
        rateSign={rateSign}
        word={waitingWord}
        bedAt={`${ROAD + 4}px`}
        without={without}
      />
      <WideLane
        height={40}
        road={ROAD}
        reading={reading}
        label={laneWords(reading)}
        part={partOf(worst?.lane?.waiting ?? 0, worst?.name)}
      />
      <LaneAxis road={ROAD} />
      <ul className={classes.nodes} data-line={nodes.clusterWide || undefined} aria-label="Nodes">
        {lanes.map((lane) => (
          <li key={lane.serving}>
            <span className={classes.pair}>
              {node(lane.serving, 'serving')}
              {lane.standby.map((name) => node(name, 'standby'))}
            </span>
            {/* A system that reports no backlog by node has the nodes here and no lanes of their own. */}
            {lane.holds.length > 0 ? (
              <>
                <WideLane
                  height={22}
                  road={0}
                  reading={{ waiting: lane.total, arriving: 0, leaving: 0, exit: 'open', tone: 'quiet' }}
                  part={partOf(lane.holds.find((l) => l.key === worstId)?.waiting ?? 0)}
                  holds={lane.holds}
                  label={nodeWords(lane.serving, lane.total, lane.holds)}
                />
                <b>
                  <Signed sign={some ? '≥' : undefined}>{count(lane.total)}</Signed>
                  {/* The node gives no figures now: these are the last ones. */}
                  {silent.has(lane.serving) ? <span className={classes.last}>last read</span> : null}
                </b>
              </>
            ) : null}
          </li>
        ))}
        {left > 0 ? (
          <li>
            <Link to={`/clusters/${clusterId}/topology`} className={classes.link}>
              {count(left)} more
            </Link>
          </li>
        ) : null}
      </ul>
    </div>
  );
}

const STATE: Record<NodeState, string> = { serving: '', standby: 'standby', silent: 'no answer' };

/** A node by its name, which opens it in Topology, and how it stands: in the system's own words when it is not well. */
function Node({
  name,
  written,
  clusterId,
  known,
  state,
}: Readonly<{
  name: string;
  /** The name as it is drawn, without what every node's name ends in. */
  written: string;
  clusterId: string;
  known: OverviewNode | undefined;
  state: NodeState;
}>) {
  const unwell = state !== 'silent' && (known?.tone === 'WARN' || known?.tone === 'DANGER');
  const words = unwell ? known.state : STATE[state];
  return (
    <span className={classes.node} data-state={state} data-tone={unwell ? known.tone : undefined}>
      <NodeGlyph state={state} />
      {/* A name too long for its column goes on in the next line: cut, it could be another node's. */}
      <span className={classes.words}>
        <Link
          to={`/clusters/${clusterId}/topology`}
          search={(known ? { node: known.id } : {}) as never}
          className={classes.link}
          title={written === name ? undefined : name}
          aria-label={written === name ? undefined : name}
        >
          {written}
        </Link>
        {words ? (
          <>
            {' '}
            <span className={classes.state}>{words}</span>
          </>
        ) : null}
      </span>
    </span>
  );
}
