import type { ReactNode } from 'react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { http, HttpResponse } from 'msw';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { ledger } from '../../test/features.ts';
import { renderWithProviders } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';
import { useShortcuts } from '../../ui/shortcuts.ts';
import { KAFKA_KINDS, KAFKA_SYSTEM } from '../../test/wire.ts';
import { setShortcutsHelpOpen, setSingleKeyShortcuts } from './shortcuts.ts';

/** Where the mocked router says the address is: an estate page unless a test opens a cluster. */
const place = vi.hoisted(() => ({ clusterId: undefined as string | undefined }));

vi.mock('@tanstack/react-router', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  useNavigate: () => () => {},
  useParams: () => (place.clusterId ? { clusterId: place.clusterId } : {}),
  Link: ({ children, to, onClick }: { children: ReactNode; to: string; onClick?: () => void }) => (
    <a href={to} onClick={onClick}>
      {children}
    </a>
  ),
}));

const { ShortcutsHelp: Help } = await import('./ShortcutsHelp.tsx');
const { useKeySequences } = await import('./useKeySequences.ts');

/** The list beside the shell's key listener, which registers what works on every page. */
function ShortcutsHelp() {
  useKeySequences(() => {});
  return <Help />;
}

/** A Kafka cluster `c1`: it has no Connections view, and says so in its ledger. */
function mockKafkaCluster() {
  server.use(
    http.get('*/api/v1/clusters/c1', () =>
      HttpResponse.json({
        id: 'c1',
        name: 'events',
        system: KAFKA_SYSTEM,
        kinds: KAFKA_KINDS,
        topology: { clusterId: 'c1', nodes: [] },
        features: ledger({}, {}, 'kafka'),
        health: { level: 'OK', splitBrain: 'NONE', notes: [], credentialRejections: [] },
      }),
    ),
  );
}

describe('ShortcutsHelp', () => {
  // The open state is shared by the header, the palette and `?`, so it outlives a test's render.
  afterEach(() => {
    setShortcutsHelpOpen(false);
    place.clusterId = undefined;
  });

  it('opens from its header button as a popover, and Escape returns focus to the button', async () => {
    renderWithProviders(<ShortcutsHelp />);
    const button = screen.getByRole('button', { name: 'Keyboard shortcuts' });

    await userEvent.click(button);
    const popover = await screen.findByRole('dialog', { name: 'Keyboard shortcuts' });
    expect(popover).toHaveTextContent('Search, jump, or act');
    const toggle = within(popover).getByLabelText(/Single-key shortcuts/);
    expect(toggle).toBeChecked();
    // Focus moves into the popover, onto its one control.
    await waitFor(() => expect(toggle).toHaveFocus());

    await userEvent.keyboard('{Escape}');
    await waitFor(() => expect(screen.queryByRole('dialog', { name: 'Keyboard shortcuts' })).not.toBeInTheDocument());
    expect(button).toHaveFocus();
  });

  it('lists each shortcut as an action and its keys, under headings that nest below the popover title', async () => {
    renderWithProviders(<ShortcutsHelp />);
    await userEvent.click(screen.getByRole('button', { name: 'Keyboard shortcuts' }));
    const popover = await screen.findByRole('dialog', { name: 'Keyboard shortcuts' });

    expect(within(popover).getByRole('heading', { level: 2, name: 'Keyboard shortcuts' })).toBeInTheDocument();
    expect(within(popover).getByRole('heading', { level: 3, name: 'Everywhere' })).toBeInTheDocument();
    expect(within(popover).queryByRole('table')).not.toBeInTheDocument();
    const everywhere = within(popover).getByRole('region', { name: 'Everywhere' });
    const term = within(everywhere).getByText('Search, jump, or act');
    expect(term.tagName).toBe('DT');
    expect(term.nextElementSibling).toHaveTextContent('CtrlK');
  });

  it('lists what the parts on screen answer, and nothing that does nothing here', async () => {
    const Part = () => {
      useShortcuts({
        title: 'Message search',
        order: 10,
        shortcuts: [
          { what: 'Stop, keeping the rows', keys: [['mod', '.']], run: () => {} },
          { what: 'Open the Queries drawer', keys: [['o']], run: () => {} },
        ],
      });
      return null;
    };
    const view = renderWithProviders(
      <>
        <ShortcutsHelp />
        <Part />
      </>,
    );
    await userEvent.click(screen.getByRole('button', { name: 'Keyboard shortcuts' }));
    const popover = await screen.findByRole('dialog', { name: 'Keyboard shortcuts' });
    const search = within(popover).getByRole('region', { name: 'Message search' });
    expect(within(search).getByText('Stop, keeping the rows').nextElementSibling).toHaveTextContent('Ctrl.');
    expect(within(popover).queryByRole('region', { name: 'In a list' })).toBeNull();

    // With the single keys off, only the one with a modifier is left.
    await userEvent.click(within(popover).getByLabelText(/Single-key shortcuts/));
    expect(within(popover).queryByText('Open the Queries drawer')).toBeNull();
    expect(within(popover).getByText('Stop, keeping the rows')).toBeInTheDocument();
    setSingleKeyShortcuts(true);

    view.rerender(
      <>
        <ShortcutsHelp />
      </>,
    );
    await waitFor(() => expect(within(popover).queryByRole('region', { name: 'Message search' })).toBeNull());
  });

  it('in a cluster lists only the views the cluster has, says how many it has not, and links to why', async () => {
    place.clusterId = 'c1';
    mockKafkaCluster();
    renderWithProviders(<ShortcutsHelp />);
    await userEvent.click(screen.getByRole('button', { name: 'Keyboard shortcuts' }));
    const popover = await screen.findByRole('dialog', { name: 'Keyboard shortcuts' });

    expect(within(popover).getByRole('heading', { level: 3, name: 'Everywhere' })).toBeInTheDocument();
    const observe = await within(popover).findByRole('region', { name: 'This cluster · Observe' });
    expect(within(observe).getByText('Go to Topology').nextElementSibling).toHaveTextContent('gt');
    // The cluster's own address, with the letter that reads as going to its top.
    expect(within(observe).getByText('Go to Overview').nextElementSibling).toHaveTextContent('gg');
    const resources = within(popover).getByRole('region', { name: 'This cluster · Resources' });
    expect(within(resources).getByText('Go to Destinations')).toBeInTheDocument();
    // A Kafka cluster has no Connections: its letter is not offered here.
    expect(within(popover).queryByText('Go to Connections')).toBeNull();
    expect(within(popover).getByText(/\d+ views are not on this cluster\./)).toBeInTheDocument();
    expect(within(popover).getByRole('link', { name: 'Supported features' })).toHaveAttribute(
      'href',
      '/clusters/c1/settings?tab=supported-features',
    );
    expect(within(popover).getByRole('region', { name: 'Estate pages' })).toBeInTheDocument();
    expect(within(popover).queryByRole('region', { name: /^In a cluster/ })).toBeNull();
  });

  it('on an estate page lists the estate first, then every cluster view as "In a cluster"', async () => {
    renderWithProviders(<ShortcutsHelp />);
    await userEvent.click(screen.getByRole('button', { name: 'Keyboard shortcuts' }));
    const popover = await screen.findByRole('dialog', { name: 'Keyboard shortcuts' });

    const estate = within(popover).getByRole('region', { name: 'Estate pages' });
    const resources = within(popover).getByRole('region', { name: 'In a cluster · Resources' });
    expect(estate.compareDocumentPosition(resources) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    expect(within(resources).getByText('Go to Connections')).toBeInTheDocument();
    expect(within(popover).queryByRole('region', { name: /^This cluster/ })).toBeNull();
    expect(within(popover).queryByText(/not on this cluster/)).toBeNull();
  });

  it('with single-key shortcuts off lists only the ones with a modifier key', async () => {
    setSingleKeyShortcuts(false);
    try {
      renderWithProviders(<ShortcutsHelp />);
      await userEvent.click(screen.getByRole('button', { name: 'Keyboard shortcuts' }));
      const popover = await screen.findByRole('dialog', { name: 'Keyboard shortcuts' });

      expect(within(popover).getByLabelText(/Single-key shortcuts/)).not.toBeChecked();
      expect(within(popover).getByText(/Single-key shortcuts are off\./)).toBeInTheDocument();
      expect(within(popover).queryByRole('region', { name: /^In a cluster/ })).toBeNull();
      expect(within(popover).queryByText('Go to the estate')).toBeNull();
    } finally {
      setSingleKeyShortcuts(true);
    }
  });
});
