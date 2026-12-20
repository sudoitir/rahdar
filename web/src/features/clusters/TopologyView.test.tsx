import type { ReactNode } from 'react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { delay, http, HttpResponse } from 'msw';
import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { renderWithProviders } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';
import {
  ARTEMIS_BEHIND,
  ARTEMIS_HEALTHY,
  KAFKA_CAPPED,
  KAFKA_NOTES,
  KAFKA_RACKS,
  KAFKA_TROUBLE,
  NOTHING_ANSWERED,
  RABBIT_ALARM,
  KAFKA_100,
  RABBIT_SPLIT,
  CLASSIC_NETWORK,
  graph,
  kafkaCluster,
} from '../../test/topologyGraphs.ts';
import type { TopologyGraph } from './api.ts';

const routerState = vi.hoisted(() => ({
  search: {} as Record<string, unknown>,
  navigate: vi.fn(),
  /** Re-renders the page that reads the address, as the router does when it changes. */
  tick: () => {},
}));

vi.mock('@tanstack/react-router', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  useParams: () => ({ clusterId: 'c1' }),
  useSearch: () => {
    const [, setTick] = (React as typeof import('react')).useState(0);
    routerState.tick = () => setTick((n) => n + 1);
    return routerState.search;
  },
  useNavigate: () => routerState.navigate,
  // The page's own links, as plain anchors: there is no router to resolve them against.
  Link: ({ to, search, children, ...rest }: { to: string; search?: Record<string, string>; children: ReactNode }) => {
    const query = new URLSearchParams(search).toString();
    return (
      <a href={query ? `${to}?${query}` : to} {...rest}>
        {children}
      </a>
    );
  },
}));

const React = await import('react');
const { TopologyView } = await import('./TopologyView.tsx');

function serve(g: TopologyGraph) {
  server.use(http.get('*/api/v1/clusters/c1/topology/graph', () => HttpResponse.json(g)));
}

/** The navigation applied to the address the page reads, as the router would. */
function followNavigation() {
  routerState.navigate.mockImplementation(
    (options: { search: (prev: Record<string, unknown>) => Record<string, unknown> }) => {
      routerState.search = options.search(routerState.search);
      routerState.tick();
    },
  );
}

const lastSearch = (prev: Record<string, unknown> = {}) =>
  (
    routerState.navigate.mock.calls.at(-1)![0] as { search: (p: Record<string, unknown>) => Record<string, unknown> }
  ).search(prev);

beforeEach(() => {
  routerState.search = {};
  routerState.navigate.mockReset();
});

describe('TopologyView', () => {
  it('is one h1, a Graph and Table choice, a health summary, the tiles and what needs attention', async () => {
    serve(ARTEMIS_HEALTHY);
    renderWithProviders(<TopologyView />);
    expect(await screen.findByRole('heading', { level: 1, name: 'Topology' })).toBeInTheDocument();
    expect(await screen.findByRole('button', { name: /^alpha\s*Serving\s*Primary/ })).toBeInTheDocument();
    expect(screen.getByRole('radio', { name: 'Diagram' })).toBeChecked();
    const strip = screen.getByRole('region', { name: 'Health' });
    expect(within(strip).getByText('Healthy')).toBeInTheDocument();
    expect(within(strip).getByText('4 of 4 nodes answered')).toBeInTheDocument();
    expect(screen.getByRole('heading', { level: 2, name: 'Needs attention' })).toBeInTheDocument();
    expect(screen.getByText('Nothing needs attention.')).toBeInTheDocument();
    expect(screen.queryByText('Partial read')).toBeNull();
  });

  it('shows its header and a loading frame, and no view switch, until the cluster has been read', async () => {
    serve(ARTEMIS_HEALTHY);
    server.use(
      http.get('*/api/v1/clusters/c1', async () => {
        await delay(150);
        return HttpResponse.json({
          id: 'c1',
          name: 'c1',
          system: { id: 'artemis', name: 'Artemis' },
          kinds: [],
          health: { level: 'OK', splitBrain: 'NONE', notes: [], credentialRejections: [] },
        });
      }),
    );
    renderWithProviders(<TopologyView />);
    expect(screen.getByText('Loading the topology')).toBeInTheDocument();
    // The header is there from the start, so nothing arrives above the frame; the switch waits for something to switch.
    expect(screen.getByRole('heading', { level: 1, name: 'Topology' })).toBeInTheDocument();
    expect(screen.queryByRole('radiogroup', { name: 'Show as' })).toBeNull();
    expect(await screen.findByRole('radiogroup', { name: 'Show as' })).toBeInTheDocument();
  });

  it('holds the place of the graph while it loads, then settles', async () => {
    serve(ARTEMIS_HEALTHY);
    renderWithProviders(<TopologyView />);
    expect(screen.getAllByRole('status')[0]).toHaveAttribute('aria-busy', 'true');
    expect(screen.getByText('Loading the topology')).toBeInTheDocument();
    await screen.findByRole('button', { name: /^alpha\s/ });
    expect(document.querySelector('[aria-busy="true"]')).toBeNull();
  });

  it('states the API problem for a system without a topology source, and offers no retry', async () => {
    server.use(
      http.get('*/api/v1/clusters/c1/topology/graph', () =>
        HttpResponse.json(
          { title: 'Not available', detail: 'ActiveMQ Classic has no topology source yet.', status: 409 },
          { status: 409, headers: { 'Content-Type': 'application/problem+json' } },
        ),
      ),
    );
    renderWithProviders(<TopologyView />);
    expect(await screen.findByText(/ActiveMQ Classic has no topology source yet\./)).toBeInTheDocument();
    expect(screen.getByText("This cluster's system does not provide a topology.")).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Retry' })).toBeNull();
    expect(screen.queryByRole('group', { name: 'Cluster topology' })).toBeNull();
    // Nothing to switch between: the Diagram and Table switch is not offered.
    expect(screen.queryByRole('radiogroup', { name: 'Show as' })).toBeNull();
  });

  it('says no node answered, and why, with a retry that reads again, never an empty diagram', async () => {
    let reads = 0;
    server.use(
      http.get('*/api/v1/clusters/c1/topology/graph', () => {
        reads += 1;
        return HttpResponse.json(NOTHING_ANSWERED);
      }),
    );
    renderWithProviders(<TopologyView />);
    expect(await screen.findByText('No node has answered')).toBeInTheDocument();
    expect(screen.getByText('Connection refused on every bootstrap address')).toBeInTheDocument();
    expect(screen.queryByRole('group', { name: 'Cluster topology' })).toBeNull();
    await userEvent.setup().click(screen.getByRole('button', { name: 'Retry' }));
    await waitFor(() => expect(reads).toBe(2));
  });

  it('states the API problem, honestly, for a cluster whose system has no topology source, with a retry', async () => {
    server.use(
      http.get('*/api/v1/clusters/c1/topology/graph', () =>
        HttpResponse.json(
          { title: 'Not supported', detail: 'This system has no topology source.', status: 501 },
          { status: 501, headers: { 'Content-Type': 'application/problem+json' } },
        ),
      ),
    );
    renderWithProviders(<TopologyView />);
    expect(await screen.findByText(/This system has no topology source\./)).toBeInTheDocument();
    expect(screen.queryByRole('group', { name: 'Cluster topology' })).toBeNull();
  });

  it('says how many answered, names the node that did not and why, and does not call the cluster healthy', async () => {
    serve(KAFKA_TROUBLE);
    renderWithProviders(<TopologyView />);
    expect(await screen.findByRole('button', { name: /^broker-3\s*Not reached\s*Broker/ })).toBeInTheDocument();
    const strip = screen.getByRole('region', { name: 'Health' });
    // The verdict and the open items are two markers, each with its term, then the count of nodes that answered.
    expect(
      within(strip)
        .getAllByRole('term')
        .map((term) => term.textContent),
    ).toEqual(['Cluster', 'Open items']);
    expect(within(strip).getByText('1 critical')).toBeInTheDocument();
    expect(within(strip).getByText('2 warning')).toBeInTheDocument();
    expect(within(strip).getByText('5 of 6 nodes answered')).toBeInTheDocument();
    expect(within(strip).getByText('Critical')).toBeInTheDocument();
    expect(within(strip).queryByText('Healthy')).toBeNull();
    expect(
      within(screen.getByRole('region', { name: /figures$/ })).getByText(
        (_, el) => el?.tagName === 'DD' && el.textContent === 'at least 3',
      ),
    ).toBeInTheDocument();
    expect(screen.getByText(/^broker-3 did not answer, so its copies could not be read/)).toBeInTheDocument();
  });

  it('lists what needs attention with where to go, and never says "nothing" of a partial read', async () => {
    serve(KAFKA_TROUBLE);
    renderWithProviders(<TopologyView />);
    const section = (await screen.findByRole('heading', { level: 2, name: 'Needs attention' })).closest('section')!;
    expect(within(section).getByText('Offline: no leader')).toBeInTheDocument();
    expect(within(section).getAllByText('orders-0')).not.toHaveLength(0);
    expect(within(section).getByRole('link', { name: 'Open orders-0' })).toHaveAttribute(
      'href',
      '/clusters/c1/kafka/partitions?topic=orders',
    );
    expect(within(section).queryByText('Nothing needs attention.')).toBeNull();
  });

  it('says what could not be read instead of "nothing needs attention" when the list is empty and the read is not whole', async () => {
    serve({ ...KAFKA_TROUBLE, attention: [] });
    renderWithProviders(<TopologyView />);
    const section = (await screen.findByRole('heading', { level: 2, name: 'Needs attention' })).closest('section')!;
    // The node that did not answer is listed, derived from its tile, and the list says the read is not whole.
    expect(within(section).getByText('broker-3')).toBeInTheDocument();
    expect(within(section).getByText(/^Not reached/)).toBeInTheDocument();
    expect(within(section).getByText(/may be missing what the unread part would show/)).toBeInTheDocument();
    // The reason is said once, among what the list could not include.
    expect(screen.getAllByText(/broker-3 did not answer, so its copies could not be read/)).toHaveLength(1);
    expect(screen.queryByText('Nothing needs attention.')).toBeNull();
  });

  it("says how many lines the cap left out, and notes the system's own limits", async () => {
    serve(KAFKA_CAPPED);
    renderWithProviders(<TopologyView />);
    expect(await screen.findByText('34 links not listed')).toBeInTheDocument();
    expect(screen.getByText(/Capped: 200 of 234 broker pairs are drawn/)).toBeInTheDocument();
  });

  it('states the notes of ZooKeeper mode and Kafka before 4.0, and that topic names are withheld', async () => {
    serve(KAFKA_NOTES);
    renderWithProviders(<TopologyView />);
    expect(await screen.findByText(/runs in ZooKeeper mode/)).toBeInTheDocument();
    expect(screen.getByText(/before 4\.0 does not report fenced brokers/)).toBeInTheDocument();
    expect(screen.getByText('Topic names are held back: you may not read destinations.')).toBeInTheDocument();
    const band = screen.getByRole('region', { name: /figures$/ });
    expect(within(band).getByText('Not reported')).toBeInTheDocument();
    // The figure's reason is said under the band, after its name.
    expect(screen.getByRole('list', { name: /^Why some .* figures are not shown$/ })).toHaveTextContent(
      /: ZooKeeper mode$/,
    );
  });

  it('writes "Not reported" for the one figure a standby has, never zero', async () => {
    serve({
      ...ARTEMIS_HEALTHY,
      nodes: ARTEMIS_HEALTHY.nodes.map((n) => ({
        ...n,
        measures: n.mark === 'standby' ? n.measures.slice(0, 3) : n.measures,
      })),
    });
    renderWithProviders(<TopologyView />);
    const tile = await screen.findByRole('button', { name: /^alpha-backup\s/ });
    const figure = within(tile).getByText('Not reported');
    expect(figure).toHaveAttribute('title', 'Standby: not serving');
    expect(tile.textContent).not.toMatch(/\b0\b/);
  });

  it('states the one figure of a tile as a number: the first with a limit, past it as it is', async () => {
    serve(RABBIT_ALARM);
    renderWithProviders(<TopologyView />);
    const tile = await screen.findByRole('button', { name: /^rabbit@r2\s/ });
    expect(within(tile).getByText('3.5 GiB of 3.2 GiB')).toBeInTheDocument();
    expect(within(tile).getByText('over its limit')).toBeInTheDocument();
  });

  it('puts the chosen node in the address by click, and the table, leaving the graph out of it', async () => {
    serve(ARTEMIS_HEALTHY);
    renderWithProviders(<TopologyView />);
    fireEvent.click(await screen.findByRole('button', { name: /^alpha-backup\s/ }), { detail: 1 });
    expect(lastSearch({ view: 'table' })).toEqual({ view: 'table', node: 'artemis:broker:a2' });
    await userEvent.setup().click(screen.getByRole('radio', { name: 'Table' }));
    expect(lastSearch({})).toEqual({ view: 'table' });
    routerState.search = { view: 'table' };
  });

  it('shows the chosen node in a panel: state, reason, every load figure with its limit, facts and links', async () => {
    routerState.search = { node: 'rabbitmq:broker:rabbit@r2' };
    serve(RABBIT_ALARM);
    renderWithProviders(<TopologyView />);
    const panel = await screen.findByRole('complementary', { name: 'Chosen node' });
    expect(await within(panel).findByRole('heading', { level: 2, name: 'rabbit@r2' })).toBeInTheDocument();
    expect(within(panel).getByText('Alarm: memory')).toBeInTheDocument();
    expect(within(panel).getByText('Publishers are blocked until memory falls below the limit')).toBeInTheDocument();
    expect(within(panel).getByText('3.5 GiB of 3.2 GiB, over its limit')).toBeInTheDocument();
    expect(within(panel).getByText('120 of 1,024')).toBeInTheDocument();
    const facts = within(panel).getByRole('group', { name: 'Node facts' });
    expect(within(facts).getByText('Role').nextElementSibling).toHaveTextContent('Cluster node');
    expect(within(facts).getByText('Version').nextElementSibling).toHaveTextContent('4.0.2');
  });

  it('says a floor as a minimum with no bar toward it, and lists a fact the header already states once', async () => {
    routerState.search = { node: 'rabbitmq:broker:rabbit@r1' };
    serve(RABBIT_ALARM);
    renderWithProviders(<TopologyView />);
    const panel = await screen.findByRole('complementary', { name: 'Chosen node' });
    expect(await within(panel).findByText('41 GiB, minimum 48 MiB')).toBeInTheDocument();
    expect(within(panel).queryByText(/of 48 MiB/)).toBeNull();
    expect(within(panel).getAllByText('Role')).toHaveLength(1);
  });

  it('lists every link of a node in full words in its panel, where the diagram lists only the ones in trouble', async () => {
    routerState.search = { node: 'kafka:broker:1' };
    serve(KAFKA_TROUBLE);
    renderWithProviders(<TopologyView />);
    const panel = await screen.findByRole('complementary', { name: 'Chosen node' });
    const lines = within(await within(panel).findByRole('region', { name: 'broker-1' })).getByRole('heading', {
      level: 3,
      name: 'Links',
    });
    expect(lines).toBeInTheDocument();
    expect(within(panel).getByText('broker-1 and broker-2: out of sync (3)')).toBeInTheDocument();
    expect(within(panel).getByText('broker-1 and broker-3: offline (2), broken')).toBeInTheDocument();
  });

  it('states a figure the system does not report, with its reason, in the panel', async () => {
    routerState.search = { node: 'artemis:broker:a2' };
    serve(ARTEMIS_HEALTHY);
    renderWithProviders(<TopologyView />);
    const panel = await screen.findByRole('complementary', { name: 'Chosen node' });
    // The figures not reported for one reason are one line, not one each, and come before the node's facts.
    expect(
      await within(panel).findByText('Memory, Disk used and Connections: not reported. Standby: not serving'),
    ).toBeInTheDocument();
    expect(within(panel).queryByText('Not reported: Standby: not serving')).toBeNull();
  });

  it('links a node to where to go next, relative to its cluster', async () => {
    routerState.search = { node: 'kafka:broker:1' };
    serve(KAFKA_RACKS);
    renderWithProviders(<TopologyView />);
    const panel = await screen.findByRole('complementary', { name: 'Chosen node' });
    expect(await within(panel).findByRole('link', { name: 'Configuration' })).toHaveAttribute(
      'href',
      '/clusters/c1/kafka/brokers/1/config',
    );
  });

  it('offers to add a management URL for a node found but not managed, and opens the flow', async () => {
    routerState.search = { node: 'artemis:broker:b2' };
    serve(ARTEMIS_BEHIND);
    renderWithProviders(<TopologyView />);
    const panel = await screen.findByRole('complementary', { name: 'Chosen node' });
    expect(await within(panel).findByText('No management URL is set')).toBeInTheDocument();
    await userEvent.setup().click(within(panel).getByRole('button', { name: 'Add a management URL' }));
    expect(await screen.findByRole('dialog', { name: /Add a management URL/ })).toBeInTheDocument();
  });

  it('offers no action for a node that needs none, and asks before anything is chosen', async () => {
    routerState.search = { node: 'artemis:broker:a1' };
    serve(ARTEMIS_HEALTHY);
    const { unmount } = renderWithProviders(<TopologyView />);
    const panel = await screen.findByRole('complementary', { name: 'Chosen node' });
    await within(panel).findByRole('heading', { level: 2, name: 'alpha' });
    expect(within(panel).queryByRole('button', { name: 'Add a management URL' })).toBeNull();
    unmount();
    routerState.search = {};
    renderWithProviders(<TopologyView />);
    expect(await screen.findByRole('heading', { level: 2, name: 'Node details' })).toBeInTheDocument();
  });

  it('says so when the address names a node the cluster does not have', async () => {
    routerState.search = { node: 'gone' };
    serve(ARTEMIS_HEALTHY);
    renderWithProviders(<TopologyView />);
    expect(await screen.findByText('Node not found')).toBeInTheDocument();
    await userEvent.setup().click(screen.getByRole('button', { name: 'Clear selection' }));
    expect(lastSearch({ node: 'gone' })).toEqual({ node: undefined });
  });

  it('draws the same facts as a table, and chooses a node from a row', async () => {
    routerState.search = { view: 'table' };
    serve(KAFKA_TROUBLE);
    renderWithProviders(<TopologyView />);
    const grid = await screen.findByRole('grid', { name: 'Nodes' });
    expect(screen.getByRole('radio', { name: 'Table' })).toBeChecked();
    expect(screen.queryByRole('group', { name: 'Cluster topology' })).toBeNull();
    for (const header of ['Node', 'State', 'Rack']) {
      expect(within(grid).getByRole('columnheader', { name: new RegExp(header) })).toBeInTheDocument();
    }
    await userEvent.setup().click(within(grid).getByText('broker-3'));
    expect(lastSearch({ view: 'table' })).toEqual({ view: 'table', node: 'kafka:broker:3' });
  });

  describe('by keyboard alone', () => {
    it('moves focus into the panel on Enter, and back to the tile on Escape', async () => {
      followNavigation();
      serve(ARTEMIS_HEALTHY);
      const user = userEvent.setup();
      renderWithProviders(<TopologyView />);
      const box = await screen.findByRole('button', { name: /^alpha-backup\s/ });
      box.focus();
      await user.keyboard('{Enter}');
      const panel = await screen.findByRole('complementary', { name: 'Chosen node' });
      const section = await within(panel).findByRole('region', { name: 'alpha-backup' });
      await waitFor(() => expect(section).toHaveFocus());
      expect(within(panel).getByText('Replicating, in sync')).toBeInTheDocument();
      await user.keyboard('{Escape}');
      await waitFor(() => expect(screen.getByRole('button', { name: /^alpha-backup\s/ })).toHaveFocus());
      expect(await screen.findByRole('heading', { level: 2, name: 'Node details' })).toBeInTheDocument();
    });

    it('returns focus to the chosen row when the panel is closed in the table view', async () => {
      routerState.search = { view: 'table', node: 'artemis:broker:a2' };
      serve(ARTEMIS_HEALTHY);
      const user = userEvent.setup();
      renderWithProviders(<TopologyView />);
      const panel = await screen.findByRole('complementary', { name: 'Chosen node' });
      await user.click(await within(panel).findByRole('button', { name: 'Close' }));
      const grid = await screen.findByRole('grid', { name: 'Nodes' });
      await waitFor(() => expect(grid.contains(document.activeElement)).toBe(true));
      expect(within(grid).getAllByRole('row')[2]).toContainElement(document.activeElement as HTMLElement);
    });

    it('closes the panel from its Close button too', async () => {
      routerState.search = { node: 'artemis:broker:a1' };
      serve(ARTEMIS_HEALTHY);
      renderWithProviders(<TopologyView />);
      await userEvent.setup().click(await screen.findByRole('button', { name: 'Close' }));
      expect(lastSearch({ node: 'artemis:broker:a1' })).toEqual({ node: undefined });
      expect(screen.getByRole('button', { name: /^alpha\s/ })).toHaveFocus();
    });

    it("puts the focus on the group's button when Close is pressed after the chosen node's group was collapsed", async () => {
      routerState.search = { node: 'artemis:broker:a1' };
      serve(ARTEMIS_HEALTHY);
      const user = userEvent.setup();
      renderWithProviders(<TopologyView />);
      await user.click(await screen.findByRole('button', { name: 'Collapse alpha pair' }));
      expect(screen.queryByRole('button', { name: /^alpha\s/ })).toBeNull();
      await user.click(screen.getByRole('button', { name: 'Close' }));
      expect(screen.getByRole('button', { name: 'Show 2 nodes in alpha pair' })).toHaveFocus();
    });

    it('reads the load first in the panel, before what the node is and where it is', async () => {
      routerState.search = { node: 'artemis:broker:a1' };
      serve(ARTEMIS_HEALTHY);
      renderWithProviders(<TopologyView />);
      const panel = await screen.findByRole('complementary', { name: 'Chosen node' });
      const load = within(panel).getByRole('heading', { name: 'Load' });
      const facts = within(panel).getByText('Role');
      expect(load.compareDocumentPosition(facts) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    });

    it('leaves focus where it is when a node is chosen with the pointer', async () => {
      followNavigation();
      serve(ARTEMIS_HEALTHY);
      renderWithProviders(<TopologyView />);
      const box = await screen.findByRole('button', { name: /^alpha\s/ });
      fireEvent.click(box, { detail: 1 });
      const panel = await screen.findByRole('complementary', { name: 'Chosen node' });
      await within(panel).findByRole('region', { name: 'alpha' });
      expect(within(panel).getByRole('region', { name: 'alpha' })).not.toHaveFocus();
    });
  });

  it('is built from the one model: a RabbitMQ network split reads the same in the strip, the tile and the links', async () => {
    serve(RABBIT_SPLIT);
    renderWithProviders(<TopologyView />);
    expect(await screen.findByRole('button', { name: /Partitioned from rabbit@r3/ })).toBeInTheDocument();
    const strip = screen.getByRole('region', { name: /figures$/ });
    expect(within(strip).getByText('Network splits')).toBeInTheDocument();
    expect(screen.getByText('rabbit@r1 and rabbit@r3: partitioned from each other, broken')).toBeInTheDocument();
    expect(screen.getAllByText('Partitioned from rabbit@r3').length).toBeGreaterThan(0);
  });

  it('draws a Classic network of brokers as two brokers with the connector drawn between them in words', async () => {
    serve(CLASSIC_NETWORK);
    renderWithProviders(<TopologyView />);

    expect(await screen.findByRole('button', { name: /^broker-a\s/ })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /^broker-b\s/ })).toBeInTheDocument();
    const link = within(screen.getByRole('list', { name: 'Network links' }));
    expect(link.getByText('Network connector a-to-b, duplex')).toBeInTheDocument();
    expect(screen.queryByText('pair')).not.toBeInTheDocument();
    const strip = screen.getByRole('region', { name: /figures$/ });
    expect(within(strip).getByText('Network links')).toBeInTheDocument();
  });

  it('reads a graph with nothing to attend to as a calm, complete one', async () => {
    serve(graph({ ...KAFKA_RACKS, system: 'kafka' }));
    renderWithProviders(<TopologyView />);
    expect(await screen.findByText('Nothing needs attention.')).toBeInTheDocument();
  });

  describe('the grouped tiles', () => {
    it('names every state and every link tone in a legend that is always the same', async () => {
      serve(ARTEMIS_HEALTHY);
      renderWithProviders(<TopologyView />);
      const legend = await screen.findByRole('list', { name: 'Legend' });
      for (const words of [
        'serving',
        'standby',
        'out of sync',
        'split brain',
        'down',
        'unmanaged',
        'in step',
        'broken',
      ]) {
        expect(within(legend).getByText(words)).toBeInTheDocument();
      }
    });

    it("states a pair's replication inside the pair, between its two tiles", async () => {
      serve(ARTEMIS_BEHIND);
      renderWithProviders(<TopologyView />);
      const pair = await screen.findByRole('group', { name: /alpha pair/ });
      expect(within(pair).getByRole('list', { name: 'Replication' })).toBeInTheDocument();
      expect(within(pair).getAllByRole('button', { name: /alpha/ }).length).toBeGreaterThan(0);
    });

    it('opens a group on the node chosen in the address, and says how many nodes a collapsed group holds', async () => {
      routerState.search = { node: 'kafka:broker:27' };
      serve(KAFKA_100);
      renderWithProviders(<TopologyView />);
      expect(await screen.findByRole('button', { name: /^kafka-b07\s/ })).toBeInTheDocument();
      expect(screen.getByRole('button', { name: 'Show 20 nodes in Rack az-a' })).toHaveAttribute(
        'aria-expanded',
        'false',
      );
      expect(screen.getByRole('button', { name: 'Collapse Rack az-b' })).toHaveAttribute('aria-expanded', 'true');
    });

    it('opens the troubled racks of a hundred brokers first and keeps the healthy ones to their headers', async () => {
      serve(KAFKA_100);
      renderWithProviders(<TopologyView />);
      await screen.findByRole('group', { name: 'Cluster topology' });
      expect(screen.getAllByText('20 of 20 serving')).toHaveLength(3);
      expect(screen.getAllByText('18 serving, 1 out of sync, 1 down')).toHaveLength(2);
      expect(screen.queryByRole('button', { name: /^kafka-a01\s/ })).toBeNull();
      expect(screen.getByRole('button', { name: /^kafka-c01\s/ })).toBeInTheDocument();
    });

    it('says the tiles are reduced above 24 nodes and points to the panel and the table', async () => {
      serve(kafkaCluster(1, 30));
      renderWithProviders(<TopologyView />);
      const notice = await screen.findByText('Reduced tiles.');
      expect(notice.closest('output')).toHaveTextContent('The panel and the table carry the figures');
      // The header's Diagram and Table switch is the one way to the table.
      expect(screen.queryByRole('button', { name: 'Show as table' })).toBeNull();
    });

    it('opens every group on Open all and collapses the healthy ones on Collapse healthy', async () => {
      serve(KAFKA_100);
      const user = userEvent.setup();
      renderWithProviders(<TopologyView />);
      await user.click(await screen.findByRole('button', { name: 'Open all' }));
      expect(screen.getByRole('button', { name: /^kafka-a01\s/ })).toBeInTheDocument();
      await user.click(screen.getByRole('button', { name: 'Collapse healthy' }));
      expect(screen.queryByRole('button', { name: /^kafka-a01\s/ })).toBeNull();
      expect(screen.getByRole('button', { name: /^kafka-c01\s/ })).toBeInTheDocument();
    });

    it('keeps one tab stop over the tiles and moves with the arrow keys, Home and End', async () => {
      serve(ARTEMIS_HEALTHY);
      const user = userEvent.setup();
      renderWithProviders(<TopologyView />);
      const tiles = await screen.findAllByRole('button', { name: /^(alpha|bravo)/ });
      expect(tiles.filter((b) => b.getAttribute('tabindex') === '0')).toHaveLength(1);
      tiles[0].focus();
      await user.keyboard('{ArrowRight}');
      expect(tiles[1]).toHaveFocus();
      await user.keyboard('{End}');
      expect(tiles[3]).toHaveFocus();
      await user.keyboard('{Home}');
      expect(tiles[0]).toHaveFocus();
    });
  });
});
