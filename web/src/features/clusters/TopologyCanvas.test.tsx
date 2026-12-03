import { describe, expect, it, vi } from 'vitest';
import { fireEvent, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { renderWithProviders } from '../../test/render.tsx';
import {
  ARTEMIS_BEHIND,
  ARTEMIS_HEALTHY,
  ARTEMIS_SPLIT,
  KAFKA_COMBINED,
  KAFKA_NOTES,
  KAFKA_RACKS,
  KAFKA_TROUBLE,
  RABBIT_SPLIT,
  graph,
  node,
} from '../../test/topologyGraphs.ts';
import type { TopologyGraph } from './api.ts';
import { DENSE_THRESHOLD } from './layout.ts';

/** jsdom lays nothing out, so a box counts as in view and the pane reports a fixed size. */
vi.mock('@xyflow/react', async (importOriginal) => {
  const actual = await importOriginal<typeof import('@xyflow/react')>();
  return {
    ...actual,
    useReactFlow: () => ({
      ...actual.useReactFlow(),
      setCenter: vi.fn(),
      getInternalNode: () => ({ internals: { positionAbsolute: { x: 0, y: 0 } } }),
    }),
    useReactFlowStoreApi: () => ({
      viewportStore: { getState: () => ({ width: 100_000, height: 100_000, transform: [0, 0, 1] }) },
    }),
  };
});

// jsdom has no SVG text metrics, which React Flow reads to put an edge's words on a background.
Object.defineProperty(SVGElement.prototype, 'getBBox', { value: () => ({ x: 0, y: 0, width: 10, height: 10 }) });

const { TopologyCanvas } = await import('./TopologyCanvas.tsx');

function draw(g: TopologyGraph, selectedId: string | null = null) {
  const onSelect = vi.fn();
  const onShowTable = vi.fn();
  const view = renderWithProviders(
    <TopologyCanvas graph={g} clusterId="c1" selectedId={selectedId} onSelect={onSelect} onShowTable={onShowTable} />,
  );
  const again = (next: TopologyGraph, selected: string | null = selectedId) =>
    view.rerender(
      <TopologyCanvas
        graph={next}
        clusterId="c1"
        selectedId={selected}
        onSelect={onSelect}
        onShowTable={onShowTable}
      />,
    );
  return { onSelect, onShowTable, again };
}

const box = (name: RegExp | string) => screen.getByRole('button', { name });
const transforms = () =>
  Object.fromEntries(
    [...document.querySelectorAll<HTMLElement>('.react-flow__node-box')].map((el) => [
      el.dataset.id,
      el.style.transform,
    ]),
  );

describe('TopologyCanvas', () => {
  it('draws every node as a box named in words, with its state, role, group and reason', () => {
    draw(KAFKA_TROUBLE);
    expect(box(/^broker-3\s*Not reached\s*Broker\s*Connection refused on broker-3:9092/)).toBeInTheDocument();
    expect(box(/^controller-9\s*Serving\s*Controller\s/)).toBeInTheDocument();
    expect(screen.getByRole('group', { name: 'Cluster topology' })).toBeInTheDocument();
  });

  it('frames each group with its label, and the nodes a quorum places', () => {
    draw(KAFKA_RACKS);
    expect(screen.getByText('Rack a')).toBeInTheDocument();
    // The quorum is a band naming its voters, and a frame where dedicated controllers are placed.
    expect(screen.getAllByText('Controller quorum')).toHaveLength(2);
  });

  it('draws a quorum of brokers as a band, not a frame: its leader, majority and each voter with its lag', () => {
    draw(KAFKA_COMBINED);
    expect(screen.getAllByText('Controller quorum')).toHaveLength(1);
    expect(screen.getByText('Leader broker-2')).toBeInTheDocument();
    expect(screen.getByText('Majority: yes')).toBeInTheDocument();
    const voters = within(screen.getByRole('list', { name: 'Controller quorum voters' })).getAllByRole('listitem');
    expect(voters.map((v) => v.textContent)).toEqual([
      'broker-1caught up',
      'broker-2leader, caught up',
      'broker-3' + '14 records behind',
    ]);
    expect(screen.getByText('Brokers')).toBeInTheDocument();
  });

  it('says a quorum has no leader and no majority, and why, in the band', () => {
    const lost = {
      ...KAFKA_COMBINED,
      groups: KAFKA_COMBINED.groups.map((g) =>
        g.kind === 'quorum'
          ? {
              ...g,
              tone: 'danger' as const,
              quorum: { leader: null, majority: false, reason: '1 of 3 voters answered' },
            }
          : g,
      ),
    };
    draw(lost);
    expect(screen.getByText('No leader')).toBeInTheDocument();
    expect(screen.getByText('No majority')).toBeInTheDocument();
    expect(screen.getByText('1 of 3 voters answered')).toBeInTheDocument();
  });

  it('draws no band when the cluster has no quorum to read', () => {
    draw(KAFKA_NOTES);
    expect(screen.queryByText('Controller quorum')).toBeNull();
  });

  it('writes up to three load figures in a box', () => {
    draw(KAFKA_RACKS);
    const first = box(/^broker-1\s/);
    expect(within(first).getByText('Leaders')).toBeInTheDocument();
    expect(within(first).getByText('121')).toBeInTheDocument();
    expect(within(first).getByText('Out of sync')).toBeInTheDocument();
  });

  it('writes "Not reported" for a figure a node that is not serving does not report, never zero', () => {
    draw(ARTEMIS_HEALTHY);
    const standby = box(/^alpha-backup\s/);
    expect(within(standby).getByText('Memory')).toBeInTheDocument();
    expect(within(standby).getAllByText('Not reported')).toHaveLength(3);
    expect(within(standby).queryByText('0 B')).toBeNull();
    expect(within(box(/^alpha\s/)).getByText('2.1 GiB')).toBeInTheDocument();
  });

  it('states a value past its limit as it is, and in words', () => {
    draw(
      graph({
        ...ARTEMIS_HEALTHY,
        system: 'rabbitmq',
        groups: [],
        nodes: [
          node({
            id: 'r',
            name: 'rabbit@r2',
            measures: [
              {
                key: 'memory',
                label: 'Memory',
                value: 3.5 * 1024 ** 3,
                limit: 3.2 * 1024 ** 3,
                limitKind: 'ceiling',
                unit: 'bytes',
                atLeast: false,
                reason: null,
              },
            ],
          }),
        ],
      }),
    );
    const memory = within(box(/^rabbit@r2/)).getByText(/3\.5 GiB/);
    expect(memory).toHaveTextContent('3.5 GiB (over its limit)');
  });

  it('draws the lines between boxes, by their words, in a list a screen reader can read', () => {
    draw(RABBIT_SPLIT);
    const list = screen.getByRole('list', { name: 'Links between nodes' });
    expect(within(list).getByText('rabbit@r1 and rabbit@r3: partitioned from each other, broken')).toBeInTheDocument();
    expect(within(list).getByText('eu.example.com:5672 to rabbit@r2: federation running (2)')).toBeInTheDocument();
  });

  it('keeps one tab stop, and moves between boxes with the arrow keys, Home and End', async () => {
    draw(KAFKA_RACKS);
    const user = userEvent.setup();
    const boxes = screen.getAllByRole('button').filter((b) => b.getAttribute('aria-pressed') !== null);
    expect(boxes.filter((b) => b.tabIndex === 0)).toHaveLength(1);
    box(/^broker-1\s/).focus();
    await user.keyboard('{ArrowDown}');
    expect(box(/^broker-2\s/)).toHaveFocus();
    await user.keyboard('{ArrowRight}');
    expect(box(/^broker-3\s/)).toHaveFocus();
    await user.keyboard('{ArrowRight}');
    expect(box(/^controller-10\s/)).toHaveFocus();
    await user.keyboard('{End}');
    expect(box(/^controller-9\s/)).toHaveFocus();
    await user.keyboard('{Home}');
    expect(box(/^broker-1\s/)).toHaveFocus();
    expect(boxes.filter((b) => b.tabIndex === 0)).toHaveLength(1);
    expect(box(/^broker-1\s/).tabIndex).toBe(0);
  });

  it('chooses a node with Enter by keyboard and with a click by pointer, and Escape clears the choice', async () => {
    const { onSelect } = draw(ARTEMIS_HEALTHY, 'artemis:broker:a1');
    const user = userEvent.setup();
    box(/^alpha\s/).focus();
    await user.keyboard('{Enter}');
    expect(onSelect).toHaveBeenLastCalledWith('artemis:broker:a1', true);
    fireEvent.click(box(/^alpha-backup\s/), { detail: 1 });
    expect(onSelect).toHaveBeenLastCalledWith('artemis:broker:a2', false);
    box(/^alpha\s/).focus();
    await user.keyboard('{Escape}');
    expect(onSelect).toHaveBeenLastCalledWith(null, false);
    expect(box(/^alpha\s/)).toHaveFocus();
    expect(box(/^alpha\s/)).toHaveAttribute('aria-pressed', 'true');
    expect(box(/^alpha-backup\s/)).toHaveAttribute('aria-pressed', 'false');
  });

  it('marks each kind of node by its shape in the legend, only the kinds the graph has', () => {
    draw(ARTEMIS_BEHIND);
    const legend = screen.getByText('serving').parentElement!.parentElement!;
    for (const word of ['serving', 'replication behind', 'discovered, no management URL', 'broken or failed']) {
      expect(within(legend).getByText(word)).toBeInTheDocument();
    }
    expect(within(legend).queryByText('split brain')).toBeNull();
  });

  it('draws a split brain as two serving boxes with no line between them', () => {
    draw(ARTEMIS_SPLIT);
    expect(screen.getAllByRole('button', { name: /Live, split brain/ })).toHaveLength(2);
    expect(screen.getByRole('list', { name: 'Links between nodes' })).toBeEmptyDOMElement();
  });

  it('does not move a box when a refresh changes only a figure, a word or a tone', () => {
    const { again } = draw(KAFKA_RACKS);
    const before = transforms();
    expect(Object.keys(before)).toHaveLength(KAFKA_RACKS.nodes.length);
    again({
      ...KAFKA_RACKS,
      observedAt: '2026-12-01T03:00:05Z',
      nodes: KAFKA_RACKS.nodes.map((n) => ({
        ...n,
        tone: 'warn',
        state: 'Serving, busy',
        measures: n.measures.map((m) => ({ ...m, value: m.value == null ? null : m.value + 5 })),
      })),
    });
    expect(box(/^broker-1\s*Serving, busy\s*Broker\s/)).toBeInTheDocument();
    expect(transforms()).toEqual(before);
  });

  it('announces a node that disappears or appears, and not the first read', () => {
    const { again } = draw(RABBIT_SPLIT);
    expect(screen.getByRole('status')).toHaveTextContent('');
    again({ ...RABBIT_SPLIT, signature: 'fewer', nodes: RABBIT_SPLIT.nodes.filter((n) => n.name !== 'rabbit@r3') });
    expect(screen.getByRole('status')).toHaveTextContent('rabbit@r3 is gone.');
    again(RABBIT_SPLIT);
    expect(screen.getByRole('status')).toHaveTextContent('rabbit@r3 appeared.');
  });

  it("announces the chosen node's new state", () => {
    const id = 'kafka:broker:3';
    const { again } = draw(KAFKA_RACKS, id);
    again(KAFKA_TROUBLE, id);
    expect(screen.getByRole('status')).toHaveTextContent('broker-3: Not reached.');
  });

  it('reduces the boxes above the bound, says so, and offers the table', async () => {
    const many = graph({
      system: 'kafka',
      groups: KAFKA_RACKS.groups,
      nodes: Array.from({ length: DENSE_THRESHOLD + 1 }, (_, i) =>
        node({ id: `kafka:broker:${i}`, name: `b${i}`, groupIds: ['rack:a'] }),
      ),
    });
    const { onShowTable } = draw(many);
    expect(screen.getByText('Reduced boxes')).toBeInTheDocument();
    expect(screen.getByText(/more than the 12 drawn in full/)).toBeInTheDocument();
    await userEvent.setup().click(screen.getByRole('button', { name: 'Show as table' }));
    expect(onShowTable).toHaveBeenCalled();
    expect(within(box(/^b0\s/)).queryByText('Memory')).toBeNull();
  });

  it('does not offer the table when the boxes are whole', () => {
    draw(KAFKA_RACKS);
    expect(screen.queryByText('Reduced boxes')).toBeNull();
  });
});
