import { useRef } from 'react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { Modal } from '@mantine/core';
import { fireEvent, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { renderWithProviders } from '../../test/render.tsx';
import { useShortcuts } from '../../ui/shortcuts.ts';

const navigate = vi.fn();
const toggleNav = vi.fn();
vi.mock('@tanstack/react-router', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  useNavigate: () => navigate,
  useParams: () => ({ clusterId: 'c1' }),
}));

const { useKeySequences, viewHotkeys } = await import('./useKeySequences.ts');
const { useFilterShortcut } = await import('./filterShortcut.ts');
const { setSingleKeyShortcuts, useShortcutsHelpOpen, setShortcutsHelpOpen } = await import('./shortcuts.ts');

function Harness({ dialog = false }: { dialog?: boolean }) {
  useKeySequences(toggleNav);
  const filter = useRef<HTMLInputElement>(null);
  useFilterShortcut(filter);
  const help = useShortcutsHelpOpen();
  return (
    <>
      <label>
        Filter subscriptions
        <input ref={filter} />
      </label>
      <button type="button">elsewhere</button>
      <p>{help ? 'help is open' : 'help is closed'}</p>
      <Modal opened={dialog} onClose={() => {}} title="Delete orders">
        <button type="button">inside</button>
      </Modal>
    </>
  );
}

afterEach(() => {
  navigate.mockClear();
  setSingleKeyShortcuts(true);
  setShortcutsHelpOpen(false);
});

describe('single-key shortcuts (ADR-0109)', () => {
  it('goes to a view with g and its letter', async () => {
    const user = userEvent.setup();
    renderWithProviders(<Harness />);
    screen.getByRole('button', { name: 'elsewhere' }).focus();
    await user.keyboard('gq');
    expect(navigate).toHaveBeenCalledWith({ to: '/clusters/c1/subscriptions' });
  });

  it('goes to Message search with g w from a cluster page', async () => {
    const user = userEvent.setup();
    renderWithProviders(<Harness />);
    screen.getByRole('button', { name: 'elsewhere' }).focus();
    await user.keyboard('gw');
    expect(navigate).toHaveBeenCalledWith({ to: '/search' });
  });

  it('is not taken while typing in a field', async () => {
    const user = userEvent.setup();
    renderWithProviders(<Harness />);
    await user.click(screen.getByRole('textbox', { name: 'Filter subscriptions' }));
    await user.keyboard('gq');
    expect(navigate).not.toHaveBeenCalled();
    expect(screen.getByRole('textbox', { name: 'Filter subscriptions' })).toHaveValue('gq');
  });

  it('never navigates away from an open dialog', async () => {
    const user = userEvent.setup();
    renderWithProviders(<Harness dialog />);
    (await screen.findByRole('button', { name: 'inside' })).focus();
    await user.keyboard('gq');
    expect(navigate).not.toHaveBeenCalled();
  });

  it('goes down and up a list with j and k, and never in the middle of g', async () => {
    const user = userEvent.setup();
    const pressed: string[] = [];
    renderWithProviders(
      <>
        <Harness />
        <div role="grid" tabIndex={0} aria-label="Queues" onKeyDown={(e) => pressed.push(e.key)} />
      </>,
    );
    screen.getByRole('grid').focus();
    await user.keyboard('jk');
    expect(pressed.filter((key) => key.startsWith('Arrow'))).toEqual(['ArrowDown', 'ArrowUp']);

    await user.keyboard('gk');
    expect(pressed.filter((key) => key.startsWith('Arrow'))).toHaveLength(2);
    expect(navigate).toHaveBeenCalledWith({ to: '/clusters/c1/artemis/configuration' });

    setSingleKeyShortcuts(false);
    await user.keyboard('j');
    expect(pressed.filter((key) => key.startsWith('Arrow'))).toHaveLength(2);
  });

  it("opens a row's menu with ., as its menu key does", async () => {
    const user = userEvent.setup();
    const pressed: string[] = [];
    renderWithProviders(
      <>
        <Harness />
        <div
          role="grid"
          tabIndex={0}
          aria-label="Queues"
          onKeyDown={(e) => pressed.push(e.shiftKey ? `Shift+${e.key}` : e.key)}
        />
      </>,
    );
    screen.getByRole('grid').focus();
    await user.keyboard('.');
    expect(pressed).toEqual(['.', 'Shift+F10']);
  });

  it('answers what a part on screen registered, and only while it is there', async () => {
    const user = userEvent.setup();
    const run = vi.fn();
    const expand = vi.fn();
    const Part = () => {
      useShortcuts({
        title: 'Message search',
        order: 10,
        shortcuts: [
          { what: 'Expand the editor', keys: [['e']], run: expand },
          { what: 'Run', keys: [['mod', 'Enter']], run },
        ],
      });
      return null;
    };
    const view = renderWithProviders(
      <>
        <Harness />
        <Part />
      </>,
    );
    screen.getByRole('button', { name: 'elsewhere' }).focus();
    await user.keyboard('e{Control>}{Enter}{/Control}');
    expect(expand).toHaveBeenCalledOnce();
    expect(run).toHaveBeenCalledOnce();

    // `g e` goes to the estate: the letter is not the page's then.
    await user.keyboard('ge');
    expect(navigate).toHaveBeenCalledWith({ to: '/' });
    expect(expand).toHaveBeenCalledOnce();

    // Turned off, the single key is silent and the one with a modifier is not.
    setSingleKeyShortcuts(false);
    await user.keyboard('e{Control>}{Enter}{/Control}');
    expect(expand).toHaveBeenCalledOnce();
    expect(run).toHaveBeenCalledTimes(2);

    view.rerender(<Harness />);
    await user.keyboard('{Control>}{Enter}{/Control}');
    expect(run).toHaveBeenCalledTimes(2);
  });

  it('folds the sidebar with mod+B, and not while typing', async () => {
    const user = userEvent.setup();
    toggleNav.mockClear();
    renderWithProviders(<Harness />);
    await user.click(screen.getByRole('textbox', { name: 'Filter subscriptions' }));
    await user.keyboard('{Control>}b{/Control}');
    expect(toggleNav).not.toHaveBeenCalled();
    screen.getByRole('button', { name: 'elsewhere' }).focus();
    await user.keyboard('{Control>}b{/Control}');
    expect(toggleNav).toHaveBeenCalledOnce();
  });

  it('does nothing when turned off', async () => {
    const user = userEvent.setup();
    setSingleKeyShortcuts(false);
    renderWithProviders(<Harness />);
    screen.getByRole('button', { name: 'elsewhere' }).focus();
    await user.keyboard('gq?');
    expect(navigate).not.toHaveBeenCalled();
    expect(screen.getByText('help is closed')).toBeInTheDocument();
  });

  it('opens the list of shortcuts with ?, and focuses the filter with /', async () => {
    const user = userEvent.setup();
    renderWithProviders(<Harness />);
    screen.getByRole('button', { name: 'elsewhere' }).focus();
    await user.keyboard('?');
    expect(screen.getByText('help is open')).toBeInTheDocument();
    screen.getByRole('button', { name: 'elsewhere' }).focus();
    await user.keyboard('/');
    expect(screen.getByRole('textbox', { name: 'Filter subscriptions' })).toHaveFocus();
  });

  it('reads the physical key on a non-Latin layout', () => {
    renderWithProviders(<Harness />);
    const target = screen.getByRole('button', { name: 'elsewhere' });
    // A Persian keyboard: the keys under G and Q.
    fireEvent.keyDown(target, { key: 'گ', code: 'KeyG' });
    fireEvent.keyDown(target, { key: 'ض', code: 'KeyQ' });
    expect(navigate).toHaveBeenCalledWith({ to: '/clusters/c1/subscriptions' });
  });
});

describe('view letters', () => {
  it("ignore a plugin's letter", () => {
    const plugin = {
      id: 'acme-notes',
      nav: [{ group: 'observe', order: 1, label: 'Notes', icon: () => null, path: 'p/acme-notes', hotkey: 'z' }],
    };
    expect(viewHotkeys([plugin as never]).has('z')).toBe(false);
  });
});
