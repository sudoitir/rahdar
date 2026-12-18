import { useEffect, useRef, type ReactNode } from 'react';
import { Link } from '@tanstack/react-router';
import { Button, Text } from '@mantine/core';

import { useSlot } from '../../kernel/slots.ts';
import { Ago } from '../../kernel/time/Ago.tsx';
import { useServerNow } from '../../kernel/time/time.ts';
import { DescriptionList, type DescriptionItem } from '../../ui/DescriptionList.tsx';
import { Notice } from '../../ui/Notice.tsx';
import { Section } from '../../ui/Section.tsx';
import { LinkEntry } from '../../ui/graph/LinkEntry.tsx';
import { LoadBar } from '../../ui/graph/LoadBar.tsx';
import { StateGlyph } from '../../ui/graph/StateGlyph.tsx';
import { stateKindOf } from '../../ui/graph/state.ts';
import { StatusBadge } from '../../ui/StatusBadge.tsx';
import linkClasses from '../../ui/InlineLink.module.css';
import type { GraphFact, GraphNode, TopologyGraph } from './api.ts';
import { clusterTarget, factWords, isOwnFact, otherGroups, placingGroup, toneBadge } from './graphFacts.ts';
import classes from './Topology.module.css';

/** A Kafka broker is named by its number: the panel says what it is. */
export function panelTitle(graph: TopologyGraph, node: GraphNode): string {
  if (graph.system === 'kafka' && /^\d+$/.test(node.name)) {
    return (node.kind === 'controller' ? 'Controller ' : 'Broker ') + node.name;
  }
  return node.name;
}

/** What a fact says: an address or an id in monospace that wraps anywhere, a time as how long ago with the exact time on hover. */
function factValue(fact: GraphFact, now: number): ReactNode {
  if (fact.kind === 'time') {
    const at = typeof fact.sort === 'number' ? fact.sort : Date.parse(fact.value ?? '');
    return Number.isFinite(at) ? <Ago at={new Date(at).toISOString()} now={now} /> : factWords(fact);
  }
  if (fact.kind === 'code' || fact.kind === 'identifier')
    return <span className={classes.mono}>{factWords(fact)}</span>;
  return factWords(fact);
}

/** An address or an id: read last, after what the node is and how it is doing. */
const isAddress = (f: GraphFact) => f.kind === 'code' || f.kind === 'identifier';

function items(graph: TopologyGraph, node: GraphNode, now: number): DescriptionItem[] {
  const groups = [placingGroup(graph, node)?.label, ...otherGroups(graph, node)].filter((g): g is string => Boolean(g));
  const facts = node.facts.filter((f) => !isOwnFact(f));
  const item = (f: GraphFact) => ({
    term: f.label,
    value: factValue(f, now),
    hint: f.hint && f.hint !== factWords(f) ? f.hint : undefined,
  });
  return [
    { term: 'Role', value: node.role },
    ...(groups.length > 0 ? [{ term: 'Group', value: groups.join(', ') }] : []),
    ...facts.filter((f) => !isAddress(f)).map(item),
    ...facts.filter(isAddress).map(item),
  ];
}

/**
 * The load figures as the panel states them: each reported one as a bar, and the ones not reported for the same reason
 * as one line ("Memory, Disk used and Connections: not reported. Standby: not serving"), not one line each.
 */
function LoadFigures({ measures }: Readonly<{ measures: GraphNode['measures'] }>) {
  const unreported = new Map<string, string[]>();
  for (const m of measures) {
    if (m.value != null) continue;
    const reason = m.reason ?? '';
    unreported.set(reason, [...(unreported.get(reason) ?? []), m.label]);
  }
  const joined = (labels: string[]) =>
    labels.length === 1 ? labels[0] : labels.slice(0, -1).join(', ') + ' and ' + labels.at(-1);
  return (
    <div className={classes.measures}>
      {measures
        .filter((m) => m.value != null || (unreported.get(m.reason ?? '')?.length ?? 0) < 2)
        .map((m) => (
          <LoadBar key={m.key} measure={m} />
        ))}
      {[...unreported]
        .filter(([, labels]) => labels.length > 1)
        .map(([reason, labels]) => (
          <Text key={reason} size="sm" c="dimmed">
            {joined(labels)}: not reported{reason ? '. ' + reason : ''}
          </Text>
        ))}
    </div>
  );
}

/** What the side panel says before a node is chosen: how to choose one, so the canvas never changes width. */
export function NodePanelPlaceholder() {
  return (
    <Section title="Node details" variant="card">
      <Text size="sm" c="dimmed">
        Choose a node, in the diagram or in the table, to read its state, every load figure with its limit, its facts
        and where to go next.
      </Text>
    </Section>
  );
}

/** What the side panel says when the address names a node the cluster no longer has. */
export function NodePanelMissing({ onClear }: Readonly<{ onClear: () => void }>) {
  return (
    <Section title="Node details" variant="card">
      <Notice
        title="Node not found"
        action={
          <Button size="xs" variant="default" onClick={onClear}>
            Clear selection
          </Button>
        }
      >
        This cluster has no node with that id. It may have been removed, or the link may be from another cluster.
      </Notice>
    </Section>
  );
}

/**
 * One chosen node, beside the diagram and not over it: its state with the reason, every load figure with its
 * limit, its facts, where to go next, and the action a node found but not yet managed carries. A key press
 * (`focusOnOpen`) moves focus here so a keyboard operator reads it; Escape, handled by the page, closes it.
 */
export function NodePanel({
  graph,
  node,
  clusterId,
  focusOnOpen,
  onAddManagementUrl,
  onClose,
}: Readonly<{
  graph: TopologyGraph;
  node: GraphNode;
  clusterId: string;
  focusOnOpen: boolean;
  /** Opens the add-a-management-URL flow for this node. */
  onAddManagementUrl: () => void;
  onClose: () => void;
}>) {
  const section = useRef<HTMLElement>(null);
  // What the enabled features mark on a node, such as a firing alert, beside its state: read first, with the load.
  const marks = useSlot('topology.node.marks');
  // Every link of this node, in full words: the diagram lists only the ones in trouble.
  const now = useServerNow(30_000);
  const nameOf = (id: string) => graph.nodes.find((n) => n.id === id)?.name ?? id;
  const lines = graph.edges.filter((e) => e.from === node.id || e.to === node.id);
  useEffect(() => {
    if (focusOnOpen) section.current?.focus({ preventScroll: true });
  }, [focusOnOpen]);
  // Escape anywhere in the panel closes it, as in the diagram: a native listener, since the panel is not a control.
  useEffect(() => {
    const panel = section.current;
    const onKey = (event: globalThis.KeyboardEvent) => {
      if (event.key !== 'Escape') return;
      event.preventDefault();
      onClose();
    };
    panel?.addEventListener('keydown', onKey);
    return () => panel?.removeEventListener('keydown', onKey);
  }, [onClose]);
  return (
    <Section
      ref={section}
      tabIndex={-1}
      title={panelTitle(graph, node)}
      variant="card"
      actionsBeside
      description={
        <span className={classes.panelState}>
          <StateGlyph kind={stateKindOf(node)} />
          <StatusBadge tone={toneBadge(node.tone)}>{node.state}</StatusBadge>
          {marks.map(({ id, Component }) => (
            <Component key={id} clusterId={clusterId} nodeIds={node.endpointIds} />
          ))}
        </span>
      }
      actions={
        <Button size="xs" variant="default" onClick={onClose}>
          Close
        </Button>
      }
    >
      {node.reason ? <Text size="sm">{node.reason}</Text> : null}
      {node.measures.length > 0 ? (
        <Section title="Load" headingLevel={3}>
          <LoadFigures measures={node.measures} />
        </Section>
      ) : null}
      <DescriptionList items={items(graph, node, now)} label="Node facts" stacked />
      {lines.length > 0 ? (
        <Section title="Links" headingLevel={3}>
          <ul className={classes.links}>
            {lines.map((line) => (
              <li key={line.id}>
                <LinkEntry
                  tone={line.tone}
                  directed={line.directed}
                  count={line.count}
                  words={line.words}
                  broken={line.broken}
                  from={nameOf(line.from)}
                  to={nameOf(line.to)}
                />
              </li>
            ))}
          </ul>
        </Section>
      ) : null}
      {node.links.length > 0 ? (
        <Section title="Go to" headingLevel={3}>
          <ul className={classes.links}>
            {node.links.map((link) => {
              const target = clusterTarget(clusterId, link.path);
              return (
                <li key={link.path}>
                  <Link to={target.to} search={target.search} className={linkClasses.link}>
                    {link.label}
                  </Link>
                </li>
              );
            })}
          </ul>
        </Section>
      ) : null}
      {node.actions.map((action) => (
        <div key={action.key}>
          <Button size="xs" variant="default" onClick={onAddManagementUrl}>
            {action.label}
          </Button>
        </div>
      ))}
    </Section>
  );
}
