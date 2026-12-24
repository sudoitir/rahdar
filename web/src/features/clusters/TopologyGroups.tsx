import {
  Fragment,
  useCallback,
  useId,
  useImperativeHandle,
  useLayoutEffect,
  useMemo,
  useRef,
  useState,
  type KeyboardEvent,
  type ReactNode,
  type Ref,
} from 'react';
import { Button, VisuallyHidden } from '@mantine/core';

import { useSlot } from '../../kernel/slots.ts';
import { GroupHeader } from '../../ui/graph/GroupHeader.tsx';
import { useShortcuts } from '../../ui/shortcuts.ts';
import { LinkEntry } from '../../ui/graph/LinkEntry.tsx';
import { STATE_ORDER, STATE_SHORT, type Tone } from '../../ui/graph/state.ts';
import { StateGlyph } from '../../ui/graph/StateGlyph.tsx';
import { Tile, type TileTier } from '../../ui/graph/Tile.tsx';
import { ToneGlyph } from '../../ui/graph/ToneGlyph.tsx';
import type { GraphEdge, GraphNode, TopologyGraph } from './api.ts';
import { nodeSentence } from './graphFacts.ts';
import {
  clusterFigure,
  clusterVersion,
  groupSummary,
  moveFocus,
  pairLinkWords,
  OPEN_HEALTHY_UP_TO,
  tileFigure,
  bridgesOf,
  linksByGroup,
  tileOrder,
  versionMark,
  votersOf,
  type Box,
  type GroupLinks,
  type GroupView,
} from './topologyView.ts';
import type { TopologyDiagram } from './useTopologyDiagram.ts';
import styles from './TopologyGroups.module.css';
import { formatNumber } from '../../ui/number.ts';

/** What a parent can ask of the diagram: put the keyboard focus back on a node's tile. */
export interface DiagramHandle {
  focusNode: (id: string) => void;
}

const LINK_TONES: ReadonlyArray<{ tone: Tone; words: string }> = [
  { tone: 'ok', words: 'in step' },
  { tone: 'warn', words: 'needs attention' },
  { tone: 'danger', words: 'broken' },
  { tone: 'unknown', words: 'not read' },
];

/**
 * The legend is part of the view, below the groups, and always names every state and every link tone the diagram can
 * show on one line, so it never changes with a refresh and, being last, moves no tile.
 */
function Legend({ graph }: Readonly<{ graph: TopologyGraph }>) {
  const marks = useSlot('topology.node.marks');
  return (
    <ul className={styles.legend} aria-label="Legend">
      {STATE_ORDER.map((kind) => (
        <li key={kind}>
          <StateGlyph kind={kind} scale="sm" />
          {STATE_SHORT[kind]}
        </li>
      ))}
      <li>
        links
        {LINK_TONES.map(({ tone, words }) => (
          <span key={tone} className={styles.legendLink}>
            <ToneGlyph tone={tone} scale="sm" />
            {words}
          </span>
        ))}
      </li>
      {marks.length > 0 && graph.nodes.some((n) => n.endpointIds.length > 0) ? (
        <li>"Alert" on a node: an alert is firing on the node</li>
      ) : null}
      {graph.nodes.some((n) => n.kind === 'external') ? (
        <li>
          outside this cluster, named by host and port; "Not linked" means no link or shovel reports a state for it
        </li>
      ) : null}
    </ul>
  );
}

/** What the enabled features mark beside a tile's name (`topology.node.marks`), such as a firing alert. */
function NodeMarks({ clusterId, nodeIds }: Readonly<{ clusterId: string; nodeIds: string[] }>) {
  const marks = useSlot('topology.node.marks');
  if (nodeIds.length === 0) return null;
  return (
    <>
      {marks.map(({ id, Component }) => (
        <Component key={id} clusterId={clusterId} nodeIds={nodeIds} />
      ))}
    </>
  );
}

interface Wiring {
  graph: TopologyGraph;
  clusterId: string;
  tier: TileTier;
  selectedId: string | null;
  tabStop: string | null;
  tile: (node: GraphNode) => ReactNode;
  /** The quiet facts a group's header states when it has no words of its own. */
  summary: (view: GroupView) => string[];
}

function Tiles({ view, wiring }: Readonly<{ view: GroupView; wiring: Wiring }>) {
  return <div className={styles.tiles}>{view.nodes.map((node) => wiring.tile(node))}</div>;
}

const linkKey = (e: GraphEdge) => e.id;

/** The links stated under a group: those in trouble, those in step while few enough to list, and the count of the rest. */
function GroupLinkList({ graph, links, label }: Readonly<{ graph: TopologyGraph; links: GroupLinks; label: string }>) {
  const name = (id: string) => graph.nodes.find((n) => n.id === id)?.name ?? id;
  const area = useRef<HTMLDivElement>(null);
  // The area is a tab stop only while it scrolls, so there is a way to read what is below the fold and no empty stop.
  const [scrolls, setScrolls] = useState(false);
  useLayoutEffect(() => {
    const el = area.current;
    if (el) setScrolls(el.scrollHeight > el.clientHeight + 1);
  });
  const entry = (e: GraphEdge) => (
    <li key={linkKey(e)}>
      <LinkEntry
        tone={e.tone}
        directed={e.directed}
        count={e.count}
        words={e.words}
        broken={e.broken}
        from={name(e.from)}
        to={name(e.to)}
      />
    </li>
  );
  const listed = [...links.trouble, ...links.inStep];
  return (
    <div
      ref={area}
      className={styles.links}
      tabIndex={scrolls ? 0 : undefined}
      role={scrolls ? 'region' : undefined}
      aria-label={scrolls ? 'Links of ' + label : undefined}
    >
      {listed.length === 0 && links.inStepCounted === 0 ? (
        <span className={styles.quiet}>No links in trouble</span>
      ) : (
        <ul className={styles.linkList} aria-label="Links">
          {listed.map(entry)}
          {links.inStepCounted > 0 ? (
            <li className={styles.quiet}>
              {formatNumber(links.inStepCounted)} {links.inStepCounted === 1 ? 'link' : 'links'} in step, not listed:
              choose a node to read its links
            </li>
          ) : null}
        </ul>
      )}
    </div>
  );
}

/** A pair: its two tiles in a fixed order, and its replication in words between them. */
function PairBody({ view, links, wiring }: Readonly<{ view: GroupView; links: GroupLinks; wiring: Wiring }>) {
  const [first, ...rest] = view.nodes;
  return (
    <div className={styles.pair}>
      {first ? wiring.tile(first) : null}
      {links.inline.length > 0 ? (
        <ul className={styles.pairLink} aria-label="Replication">
          {links.inline.map((e) => (
            <li key={linkKey(e)}>
              <LinkEntry
                tone={e.tone}
                directed={e.directed}
                count={e.count}
                oneLine
                {...pairLinkWords(
                  e,
                  view.group.words,
                  view.nodes.map((n) => n.state),
                )}
              />
            </li>
          ))}
        </ul>
      ) : null}
      {rest.map((node) => wiring.tile(node))}
    </div>
  );
}

/** The network link between two neighbouring groups, as a line from one box to the next with its words above it. */
function Bridge({ links }: Readonly<{ links: GraphEdge[] }>) {
  const tone = links.some((e) => e.tone === 'danger' || e.broken)
    ? 'danger'
    : links.some((e) => e.tone !== 'ok')
      ? 'warn'
      : 'ok';
  return (
    <ul className={styles.bridge} aria-label="Network links" data-tone={tone}>
      {links.map((e) => (
        <li key={linkKey(e)} className={styles.bridgeLink}>
          <LinkEntry tone={e.tone} directed={e.directed} count={e.count} words={e.words} broken={e.broken} />
          <span className={styles.bridgeLine} aria-hidden="true" />
        </li>
      ))}
    </ul>
  );
}

const MAJORITY = (m: boolean | null | undefined) =>
  m === true ? 'Majority: yes' : m === false ? 'No majority' : 'Majority not reported';

function GroupBox({
  view,
  open,
  links,
  wiring,
  onToggle,
}: Readonly<{
  view: GroupView;
  open: boolean;
  links: GroupLinks;
  wiring: Wiring;
  onToggle: () => void;
}>) {
  const id = useId();
  const { group } = view;
  const quorum = group.quorum;
  const voters = view.band ? votersOf(wiring.graph, group) : [];
  // A pair states its own link inline and needs no area unless it has another. Any other group keeps an area of fixed
  // height as soon as the cluster has a link at all, so one appearing in it moves nothing.
  const hasLinks = links.trouble.length + links.inStep.length + links.inStepCounted > 0;
  const showLinks = !view.band && (group.kind === 'pair' ? hasLinks : wiring.graph.edges.length > 0);
  return (
    <div
      role="group"
      className={styles.group}
      data-kind={group.kind}
      data-tone={view.tone}
      data-open={open}
      data-group={group.id}
      aria-labelledby={id + '-label'}
    >
      <GroupHeader
        group={{ ...group, tone: view.tone }}
        counts={view.counts}
        nodeCount={view.size}
        open={open}
        controls={id + '-body'}
        labelId={id + '-label'}
        reserveWords={!view.band}
        summary={wiring.summary(view)}
        wordLines={group.kind === 'pair' ? 1 : 2}
        onToggle={onToggle}
      />
      {view.band ? (
        <p className={styles.facts}>
          <span>{quorum?.leader ? 'Leader ' + quorum.leader : 'No leader'}</span>
          <span data-tone={quorum?.majority === false ? 'danger' : undefined}>{MAJORITY(quorum?.majority)}</span>
          {quorum?.reason ? <span>{quorum.reason}</span> : null}
        </p>
      ) : null}
      {open ? (
        <div id={id + '-body'} className={styles.body}>
          {view.band ? (
            <ul className={styles.voters} aria-label={group.label + ' voters'}>
              {voters.map((v) => (
                <li key={v.id}>
                  {v.name}: {v.leader ? 'leader, ' : ''}
                  {v.lag}
                </li>
              ))}
            </ul>
          ) : null}
          {group.kind === 'pair' ? (
            <PairBody view={view} links={links} wiring={wiring} />
          ) : (
            <Tiles view={view} wiring={wiring} />
          )}
          {showLinks ? <GroupLinkList graph={wiring.graph} links={links} label={group.label} /> : null}
        </div>
      ) : null}
    </div>
  );
}

/**
 * The topology as groups of tiles in ordinary document flow (ADR-0268): a controller quorum as a band above, the groups
 * side by side and wrapping, the brokers outside the cluster last. A group has a header with its health in words and
 * glyphs, and a button that opens and closes it; links are stated in words under their group. There is no pan, zoom or
 * drawn line. The tiles are one tab stop: arrows move between them, Home and End go to the ends, Enter chooses and
 * Escape clears the choice and keeps focus. Where each tile sits depends on ids and groups alone, so a refresh that
 * changes a word or a figure moves nothing.
 */
export function TopologyGroups({
  graph,
  clusterId,
  diagram,
  selectedId,
  onSelect,
  handle,
}: Readonly<{
  graph: TopologyGraph;
  clusterId: string;
  diagram: TopologyDiagram;
  selectedId: string | null;
  /** A tile was chosen (a node's id), or the choice was cleared (null); `viaKeyboard` says how. */
  onSelect: (nodeId: string | null, viaKeyboard: boolean) => void;
  handle?: Ref<DiagramHandle>;
}>) {
  const { views, tier, open, message } = diagram;
  const keysId = useId();
  const elements = useRef(new Map<string, HTMLButtonElement>());
  const [focused, setFocused] = useState<string | null>(null);
  const bridges = useMemo(
    () =>
      bridgesOf(
        graph,
        views.filter((v) => !v.band),
      ),
    [graph, views],
  );
  const linkMap = linksByGroup(graph, views, bridges.ids);
  const shared = useMemo(() => clusterFigure(graph), [graph]);
  const majority = useMemo(() => clusterVersion(graph), [graph]);
  const root = useRef<HTMLDivElement>(null);
  const shown = tileOrder(views.filter((v) => open[v.group.id]));
  const tabStop = [focused, selectedId].find((id) => id && shown.includes(id)) ?? shown[0] ?? null;
  useShortcuts({
    title: 'In the topology',
    order: 20,
    shortcuts: [
      { what: 'Next or previous node', keys: [['←'], ['→']] },
      { what: 'Node above or below', keys: [['↑'], ['↓']] },
      { what: 'First or last node', keys: [['Home'], ['End']] },
      { what: 'Choose the node', keys: [['Enter'], ['Space']] },
      { what: 'Clear the choice', keys: [['Escape']] },
    ],
  });
  const latestViews = useRef(views);
  latestViews.current = views;

  useImperativeHandle(
    handle,
    () => ({
      // A tile in a group the operator collapsed is not there: the group's own button takes the focus instead.
      focusNode: (id) => {
        const tile = elements.current.get(id);
        if (tile) return tile.focus({ preventScroll: true });
        const group = latestViews.current.find((v) => v.nodes.some((n) => n.id === id));
        const toggle = group
          ? root.current?.querySelector<HTMLButtonElement>(
              '[data-group="' + CSS.escape(group.group.id) + '"] button[aria-expanded]',
            )
          : null;
        toggle?.focus({ preventScroll: true });
      },
    }),
    [],
  );

  const onKeyDown = (current: string, event: KeyboardEvent<HTMLButtonElement>) => {
    if (event.key === 'Escape') {
      if (selectedId) {
        event.preventDefault();
        onSelect(null, false);
      }
      return;
    }
    const boxes = new Map<string, Box>();
    if (event.key === 'ArrowUp' || event.key === 'ArrowDown') {
      for (const id of shown) {
        const r = elements.current.get(id)?.getBoundingClientRect();
        if (r) boxes.set(id, { left: r.left, right: r.right, top: r.top, bottom: r.bottom });
      }
    }
    const next = moveFocus(event.key, shown, boxes, current);
    if (!next) return;
    event.preventDefault();
    elements.current.get(next)?.focus();
  };

  // Tiles are memoised: they get handlers whose identity never changes, which read the latest of what they need.
  const latest = useRef({ onKeyDown, onSelect });
  useLayoutEffect(() => {
    latest.current = { onKeyDown, onSelect };
  });
  const handleKey = useCallback(
    (id: string, event: KeyboardEvent<HTMLButtonElement>) => latest.current.onKeyDown(id, event),
    [],
  );
  const handleSelect = useCallback((id: string, viaKeyboard: boolean) => latest.current.onSelect(id, viaKeyboard), []);
  const handleFocus = useCallback((id: string) => setFocused(id), []);
  const register = useCallback((id: string, element: HTMLButtonElement | null) => {
    if (element) elements.current.set(id, element);
    else elements.current.delete(id);
  }, []);
  const renderMarks = useCallback(
    (node: GraphNode) => <NodeMarks clusterId={clusterId} nodeIds={node.endpointIds} />,
    [clusterId],
  );

  const wiring: Wiring = {
    graph,
    clusterId,
    tier,
    selectedId,
    tabStop,
    summary: (view) => groupSummary(view, shared, majority),
    tile: (node) => (
      <Tile
        key={node.id}
        node={node}
        tier={tier}
        figure={tileFigure(node, shared)}
        selected={node.id === selectedId}
        tabStop={node.id === tabStop}
        description={nodeSentence(graph, node)}
        tag={versionMark(node, majority)}
        renderMarks={renderMarks}
        onSelect={handleSelect}
        onKeyDown={handleKey}
        onFocus={handleFocus}
        register={register}
      />
    ),
  };

  const bands = views.filter((v) => v.band);
  const groups = views.filter((v) => !v.band);
  const box = (v: GroupView) => (
    <GroupBox
      key={v.group.id}
      view={v}
      open={open[v.group.id] ?? false}
      links={linkMap.get(v.group.id)!}
      wiring={wiring}
      onToggle={() => diagram.toggle(v.group.id)}
    />
  );

  return (
    <div
      ref={root}
      className={styles.diagram}
      data-tier={tier}
      role="group"
      aria-label="Cluster topology"
      aria-describedby={keysId}
    >
      {tier !== 'full' || graph.nodes.length > OPEN_HEALTHY_UP_TO ? (
        <div className={styles.toolbar}>
          {tier === 'full' ? null : (
            // One quiet line of text above the groups: it explains the tiles; the header's switch offers the table.
            <output className={styles.reduced}>
              <strong>Reduced tiles.</strong> {graph.nodes.length} nodes: each tile shows
              {tier === 'compact'
                ? ' its name, its state and one figure'
                : ' its name, a word when it is not serving, and one figure'}
              . The panel and the table carry the figures, the reasons and every node.
            </output>
          )}
          {graph.nodes.length > OPEN_HEALTHY_UP_TO ? (
            <div className={styles.actions}>
              <Button size="xs" variant="default" onClick={diagram.openAll}>
                Open all
              </Button>
              <Button size="xs" variant="default" onClick={diagram.collapseHealthy}>
                Collapse healthy
              </Button>
            </div>
          ) : null}
        </div>
      ) : null}
      {bands.map(box)}
      <div className={styles.groups} data-racks={groups.some((v) => v.group.kind === 'rack') || undefined}>
        {bridges.chains.map((chain) =>
          chain.length === 1 ? (
            box(chain[0])
          ) : (
            <div key={chain[0].group.id} className={styles.chain}>
              {chain.map((v, i) => (
                <Fragment key={v.group.id}>
                  {i > 0 ? <Bridge links={bridges.between.get(chain[i - 1].group.id) ?? []} /> : null}
                  {box(v)}
                </Fragment>
              ))}
            </div>
          ),
        )}
      </div>
      <Legend graph={graph} />
      <VisuallyHidden id={keysId}>
        Arrow keys move between tiles, Home and End go to the first and the last, Enter chooses one and opens its panel,
        and Escape closes the panel and keeps focus on the tile. A tile in a collapsed group is reached by opening the
        group; the table lists every node.
      </VisuallyHidden>
      <VisuallyHidden role="status">{message}</VisuallyHidden>
    </div>
  );
}
