import { Component, type ReactNode } from 'react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { act, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { renderWithProviders } from '../../test/render.tsx';
import { lazySlot } from './lazy.tsx';

describe('lazySlot', () => {
  it('holds a named, sized frame until the contribution arrives, then shows it', async () => {
    let arrive: () => void = () => {};
    const Slot = lazySlot(
      () =>
        new Promise<{ Card: () => React.ReactNode }>((resolve) => {
          arrive = () => resolve({ Card: () => <p>the card</p> });
        }),
      'Card',
      '9rem',
    );
    // The slot suspends while it renders, so the render is awaited inside act.
    await act(async () => {
      renderWithProviders(<Slot />);
    });

    const loading = screen.getByRole('status');
    expect(loading).toHaveTextContent('Loading');
    expect(loading.getAttribute('style')).toContain('9rem');
    await act(async () => {
      arrive();
    });
    expect(await screen.findByText('the card')).toBeInTheDocument();
    expect(screen.queryByRole('status')).not.toBeInTheDocument();
  });

  describe('when its code cannot be loaded', () => {
    /** What the browser throws for a chunk an upgrade has replaced, and what Vite throws for its style sheet. */
    const GONE = 'Failed to fetch dynamically imported module: http://rahdar/assets/Card-abc.js';
    const reload = vi.fn();
    const card = { Card: () => <p>the card</p> };

    /** The route's error page: it says what failed, and Retry renders the view again. */
    class Boundary extends Component<{ children: ReactNode }, { error: Error | null }> {
      state = { error: null as Error | null };
      static getDerivedStateFromError(error: Error) {
        return { error };
      }
      render() {
        if (!this.state.error) return this.props.children;
        return (
          <button type="button" onClick={() => this.setState({ error: null })}>
            Retry: {this.state.error.message}
          </button>
        );
      }
    }

    beforeEach(() => {
      sessionStorage.clear();
      reload.mockClear();
      vi.stubGlobal('location', { ...window.location, reload });
      vi.spyOn(console, 'error').mockImplementation(() => {});
    });
    afterEach(() => {
      vi.unstubAllGlobals();
      vi.restoreAllMocks();
    });

    async function show(load: () => Promise<typeof card>) {
      const Slot = lazySlot(load, 'Card');
      return act(async () =>
        renderWithProviders(
          <Boundary>
            <Slot />
          </Boundary>,
        ),
      );
    }

    it.each([GONE, 'Unable to preload CSS for /assets/Card-abc.css'])(
      'reloads the page once in a session, and then says so: %s',
      async (message) => {
        const load = vi.fn(() => Promise.reject(new Error(message)));
        const first = await show(load);
        expect(reload).toHaveBeenCalledTimes(1);
        // The page is on its way out: no error flashes up before it goes.
        expect(screen.queryByRole('button')).not.toBeInTheDocument();
        first.unmount();

        await show(load);
        expect(await screen.findByRole('button', { name: `Retry: ${message}` })).toBeInTheDocument();
        expect(reload).toHaveBeenCalledTimes(1);
      },
    );

    it('does not reload for an error of the code itself', async () => {
      await show(() => Promise.reject(new Error('x is not a function')));
      expect(await screen.findByRole('button', { name: 'Retry: x is not a function' })).toBeInTheDocument();
      expect(reload).not.toHaveBeenCalled();
    });

    it('asks for the code again when the reader retries', async () => {
      sessionStorage.setItem(`as:reload:${GONE}`, '1');
      let there = false;
      const load = vi.fn(() => (there ? Promise.resolve(card) : Promise.reject(new Error(GONE))));
      await show(load);
      const retry = await screen.findByRole('button', { name: `Retry: ${GONE}` });
      there = true;
      await userEvent.click(retry);
      expect(await screen.findByText('the card')).toBeInTheDocument();
    });

    it('leaves nothing unhandled when preloading fails, and does not reload under the pointer', async () => {
      const unhandled = vi.fn();
      process.on('unhandledRejection', unhandled);
      try {
        lazySlot(() => Promise.reject<typeof card>(new Error(GONE)), 'Card').preload();
        await new Promise((resolve) => setTimeout(resolve, 20));
        expect(unhandled).not.toHaveBeenCalled();
        expect(reload).not.toHaveBeenCalled();
      } finally {
        process.off('unhandledRejection', unhandled);
      }
    });
  });
});
