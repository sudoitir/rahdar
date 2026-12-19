import type { ReactNode } from 'react';
import { useQuery } from '@tanstack/react-query';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { MantineProvider } from '@mantine/core';
import { act, render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';

import { theme } from '../../theme.ts';
import {
  installPauseSeam,
  isPollingPaused,
  markPendingChange,
  mountRefetch,
  setPollingPaused,
} from '../api/polling.ts';
import { ApiError } from '../api/request.ts';
import { publish } from '../stream/streamStatus.ts';
import { FreshnessMark } from './FreshnessMark.tsx';

/**
 * A screen with one observed query, which is what the bar reports on. The fetch
 * count is the assertion surface: pause must not refetch it, resume must.
 *
 * The interval is a plain number, as any hook or plugin declares it: pause is the
 * query client's job, not the hook's (ADR-0118).
 */
function Screen({
  fetcher,
  intervalMs,
  id = 'probe',
}: {
  fetcher: () => Promise<string>;
  intervalMs?: number;
  id?: string;
}) {
  const q = useQuery({
    queryKey: [id],
    queryFn: fetcher,
    refetchInterval: intervalMs,
  });
  return <div>{q.data ?? 'pending'}</div>;
}

/** Both halves of the pause seam, exactly as `main.tsx` wires them. */
function makeClient() {
  installPauseSeam();
  return new QueryClient({
    defaultOptions: {
      // `gcTime` is finite rather than 0 so an unmounted query survives long
      // enough to be re-observed, which is what navigating away and back does.
      queries: { retry: false, gcTime: 60_000, staleTime: 0, refetchOnMount: mountRefetch() },
    },
  });
}

function harness(ui: ReactNode, qc: QueryClient = makeClient()) {
  return render(
    <MantineProvider theme={theme} defaultColorScheme="dark">
      <QueryClientProvider client={qc}>
        <FreshnessMark />
        {ui}
      </QueryClientProvider>
    </MantineProvider>,
  );
}

/** The stream a test publishes a status for, dropped after it so no status leaks into the next. */
const streamOwner = Symbol('test-stream');

afterEach(() => {
  setPollingPaused(false);
  publish(streamOwner, null);
});

describe('FreshnessMark', () => {
  it('shows its words only, and the age of the data only in a tooltip opened by focus', async () => {
    // Seventeen hooks poll on no interval at all. The page looked identical whether its data arrived a second or an
    // hour ago; the age is now one focus away, and never ticks in the header.
    harness(<Screen fetcher={() => Promise.resolve('ok')} />);
    await screen.findByText('ok');
    const mark = await screen.findByRole('group', { name: 'Data polling' });
    expect(screen.queryByText(/updated .* ago/)).toBeNull();

    act(() => mark.focus());

    const tip = await screen.findByRole('tooltip');
    expect(tip).toHaveTextContent('Refreshed on an interval; no live stream on this page.');
    expect(tip).toHaveTextContent(/Showing data from \d{4}-\d\d-\d\d \d\d:\d\d:\d\d.* \(\d+s ago\)/);
  });

  it.each([
    ['live', 'Live', 'Updates arrive over the live stream.'],
    ['reconnecting', 'Reconnecting', 'Reconnecting to the live stream.'],
    ['connecting', 'Reconnecting', 'Reconnecting to the live stream.'],
  ] as const)('with the stream %s says "%s", and its sentence in the tooltip', async (status, word, sentence) => {
    harness(<Screen fetcher={() => Promise.resolve('ok')} />);
    await screen.findByText('ok');

    act(() => publish(streamOwner, status));

    const mark = await screen.findByRole('group', { name: `Data ${word.toLowerCase()}` });
    expect(mark).toHaveTextContent(word);
    act(() => mark.focus());
    expect(await screen.findByRole('tooltip')).toHaveTextContent(sentence);
  });

  it.each([
    ['a gateway answers for it', () => new ApiError(502, {})],
    ['no response arrives', () => new TypeError('Failed to fetch')],
    ['a proxy answers with a page that is not JSON', () => new SyntaxError('Unexpected token <')],
  ])('says offline when the server could not answer: %s', async (_, failure) => {
    harness(<Screen fetcher={() => Promise.reject(failure())} />);

    const mark = await screen.findByRole('group', { name: 'Data offline' });
    expect(mark).toHaveTextContent('Offline');
    act(() => mark.focus());
    // Offline never claims the data is fresh: no age is counted for it.
    const tip = await screen.findByRole('tooltip');
    expect(tip).toHaveTextContent('Rahdar cannot reach the server.');
    expect(tip).not.toHaveTextContent(/ago|updated/);
  });

  it("does not blame the server for a bug in the view's own code", async () => {
    // A TypeError the view threw is the console's bug: the page is failing, but nothing says the server is gone.
    harness(
      <Screen fetcher={() => Promise.reject(new TypeError("Cannot read properties of undefined (reading 'name')"))} />,
    );

    const mark = await screen.findByRole('group', { name: 'Data offline' });
    act(() => mark.focus());
    expect(await screen.findByRole('tooltip')).not.toHaveTextContent('cannot reach the server');
  });

  it("is not offline when Rahdar answered one view's request with a problem, and says part of the page failed", async () => {
    const problem = new ApiError(503, { type: 'https://rahdar.dev/problems/unavailable', title: 'Unavailable' });
    harness(
      <>
        <Screen fetcher={() => Promise.resolve('ok')} />
        <Screen id="view" fetcher={() => Promise.reject(problem)} />
      </>,
    );
    await screen.findByText('ok');

    const mark = await screen.findByRole('group', { name: 'Data polling' });
    act(() => mark.focus());
    expect(await screen.findByRole('tooltip')).toHaveTextContent(
      'Part of this page could not load; it says why where it failed.',
    );
  });

  it('says offline, and that every request fails, when Rahdar answers every request on the page with a problem', async () => {
    const problem = new ApiError(500, { type: 'https://rahdar.dev/problems/internal-error', title: 'Internal error' });
    harness(<Screen fetcher={() => Promise.reject(problem)} />);

    const mark = await screen.findByRole('group', { name: 'Data offline' });
    act(() => mark.focus());
    const tip = await screen.findByRole('tooltip');
    expect(tip).toHaveTextContent('Every request on this page is failing.');
    expect(tip).not.toHaveTextContent('cannot reach');
  });

  it.each([403, 404])(
    'does not say offline when the server answered %i: it is reachable, the data is not the caller’s',
    async (status) => {
      harness(<Screen fetcher={() => Promise.reject(new ApiError(status, { title: 'Refused' }))} />);

      expect(await screen.findByRole('group', { name: 'Data polling' })).toBeInTheDocument();
      expect(screen.queryByRole('group', { name: 'Data offline' })).not.toBeInTheDocument();
    },
  );

  it('renders the pause control differently when paused, by more than colour', async () => {
    const user = userEvent.setup();
    harness(<Screen fetcher={() => Promise.resolve('ok')} />);
    await screen.findByText('ok');

    const pause = screen.getByRole('button', { name: 'Pause auto-refresh' });
    expect(pause).toHaveAttribute('aria-pressed', 'false');
    const before = pause.className;

    await user.click(pause);

    const resume = await screen.findByRole('button', { name: 'Resume auto-refresh' });
    expect(resume).toHaveAttribute('aria-pressed', 'true');
    expect(resume.className).not.toBe(before);
  });

  it('does not refetch a held query when a paused screen is opened', async () => {
    const qc = makeClient();
    const fetcher = vi.fn().mockResolvedValue('ok');
    const view = harness(<Screen fetcher={fetcher} />, qc);
    await screen.findByText('ok');
    expect(fetcher).toHaveBeenCalledTimes(1);

    act(() => setPollingPaused(true));
    view.unmount();

    // The same query key observed again, against the same cache — which is what
    // navigating away and back does. Before this, `refetchOnMount` refetched every
    // stale query and pause covered only the intervals.
    harness(<Screen fetcher={fetcher} />, qc);
    expect(await screen.findByText('ok')).toBeInTheDocument();
    await waitFor(() => expect(fetcher).toHaveBeenCalledTimes(1));
  });

  it('pausing says so, and stops the interval', async () => {
    vi.useFakeTimers();
    try {
      const fetcher = vi.fn().mockResolvedValue('ok');
      harness(<Screen fetcher={fetcher} intervalMs={1_000} />);
      await vi.advanceTimersByTimeAsync(0);
      expect(fetcher).toHaveBeenCalledTimes(1);

      // Toggled through the signal rather than the button: the button's click is
      // covered above, and fake timers make pointer events fiddly.
      act(() => setPollingPaused(true));
      expect(isPollingPaused()).toBe(true);
      expect(screen.getByRole('group', { name: 'Data paused' })).toHaveTextContent('Paused');

      // Not one more tick: the armed interval checks the seam when it fires.
      await vi.advanceTimersByTimeAsync(10_000);
      expect(fetcher).toHaveBeenCalledTimes(1);
    } finally {
      vi.useRealTimers();
    }
  });

  it('resuming starts the interval again', async () => {
    vi.useFakeTimers();
    try {
      const fetcher = vi.fn().mockResolvedValue('ok');
      harness(<Screen fetcher={fetcher} intervalMs={1_000} />);
      await vi.advanceTimersByTimeAsync(0);

      act(() => setPollingPaused(true));
      await vi.advanceTimersByTimeAsync(5_000);
      const paused = fetcher.mock.calls.length;

      // A live signal arriving while paused is a backlog the mark reports; resuming
      // is about to fetch it, so leaving the report standing would call a live
      // screen stale.
      act(() => markPendingChange());
      act(() => screen.getByRole('group', { name: 'Data paused' }).focus());
      await vi.advanceTimersByTimeAsync(500);
      // Under fake timers the tooltip's own transition never starts, so it is mounted but not yet drawn.
      expect(screen.getByRole('tooltip', { hidden: true })).toHaveTextContent('New data is available.');

      // Resuming refetches the screen at once, not one interval later.
      act(() => setPollingPaused(false));
      await vi.advanceTimersByTimeAsync(0);
      expect(fetcher.mock.calls).toHaveLength(paused + 1);

      // And the interval runs again.
      await vi.advanceTimersByTimeAsync(3_000);
      expect(fetcher.mock.calls.length).toBeGreaterThan(paused + 1);
      expect(screen.queryByText(/New data is available/)).toBeNull();
    } finally {
      vi.useRealTimers();
    }
  });

  it('still fetches a query that has never resolved, even while paused', async () => {
    // Suspending a first fetch hands the operator an empty screen. They paused a
    // screen showing data to stop it moving, not to stop data existing.
    act(() => setPollingPaused(true));
    const fetcher = vi.fn().mockResolvedValue('ok');
    harness(<Screen fetcher={fetcher} />);

    expect(await screen.findByText('ok')).toBeInTheDocument();
    expect(fetcher).toHaveBeenCalledTimes(1);
  });

  it('reserves the width of every word it can say, so no state moves the controls after it', async () => {
    const view = harness(<Screen fetcher={() => Promise.resolve('ok')} />);
    await screen.findByText('ok');

    const reserved = [...view.container.querySelectorAll('[data-word]')].map((el) => el.getAttribute('data-word'));
    expect(reserved.sort()).toEqual(['Live', 'Offline', 'Paused', 'Polling', 'Reconnecting']);
  });

  it('changes nothing in the header over five seconds of an unchanging screen', async () => {
    vi.useFakeTimers();
    try {
      const view = harness(<Screen fetcher={() => Promise.resolve('ok')} />);
      await vi.advanceTimersByTimeAsync(0);
      const before = view.container.innerHTML;

      await vi.advanceTimersByTimeAsync(5_000);

      expect(view.container.innerHTML).toBe(before);
      // The mark owns no live region: the banner under the header says the state's changes.
      expect(screen.queryByRole('status')).toBeNull();
    } finally {
      vi.useRealTimers();
    }
  });
});
