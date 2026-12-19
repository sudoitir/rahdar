import type { ReactNode } from 'react';
import { QueryClient, QueryClientProvider, useQuery } from '@tanstack/react-query';
import { MantineProvider } from '@mantine/core';
import { act, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { theme } from '../../theme.ts';
import {
  installPauseSeam,
  isPollingPaused,
  markPendingChange,
  mountRefetch,
  setPollingPaused,
} from '../api/polling.ts';
import { ApiError } from '../api/request.ts';
import { EventSourceStub } from '../../test/setup.ts';
import { onReconnectNow } from '../stream/sse.ts';
import { publish } from '../stream/streamStatus.ts';
import { FreshnessBanner, RECONNECT_GRACE_MS } from './FreshnessBanner.tsx';
import { FreshnessMark } from './FreshnessMark.tsx';

/** A screen with one observed query: the banner reports on what the screen observes, as the mark does. */
function Screen({ fetcher, id = 'probe' }: { fetcher: () => Promise<string>; id?: string }) {
  const q = useQuery({ queryKey: [id], queryFn: fetcher });
  return <div>{q.data ?? 'pending'}</div>;
}

function makeClient() {
  installPauseSeam();
  return new QueryClient({
    defaultOptions: { queries: { retry: false, gcTime: 60_000, staleTime: 0, refetchOnMount: mountRefetch() } },
  });
}

function harness(ui: ReactNode, qc: QueryClient = makeClient()) {
  return render(
    <MantineProvider theme={theme} defaultColorScheme="dark">
      <QueryClientProvider client={qc}>
        <FreshnessMark />
        <FreshnessBanner />
        {ui}
      </QueryClientProvider>
    </MantineProvider>,
  );
}

const ok = () => Promise.resolve('ok');
/** A proxy speaking for a Rahdar it cannot reach: a gateway status with no problem document of Rahdar's. */
const down = () => Promise.reject(new ApiError(502, {}));
/** Rahdar answering one request with a problem of its own: the server is there, this one view failed. */
const refusedByRahdar = () =>
  Promise.reject(
    new ApiError(503, { type: 'https://rahdar.dev/problems/unavailable', title: 'Unavailable', status: 503 }),
  );
const stream = Symbol('test-stream');
/** What the hidden status region says: the banner owns the page's one announcement of a state change. */
const said = () => screen.getByRole('status').textContent;
/** The banner's bold lead: the words that are also said in the status region, so a plain text query would find two. */
const lead = (words: string) => screen.findByText(words, { selector: 'strong' });
const advance = (ms: number) => act(async () => void (await vi.advanceTimersByTimeAsync(ms)));

beforeEach(() => EventSourceStub.reset());
afterEach(() => {
  setPollingPaused(false);
  publish(stream, null);
  vi.useRealTimers();
});

describe('FreshnessBanner', () => {
  it('is not there on a first paint that loads normally, and its status region is empty', async () => {
    harness(<Screen fetcher={ok} />);

    await screen.findByText('ok');
    expect(screen.queryByRole('button', { name: 'Retry now' })).toBeNull();
    expect(screen.queryByRole('button', { name: 'Resume' })).toBeNull();
    expect(said()).toBe('');
  });

  it('says Offline at once, with the time of the data and Retry now', async () => {
    harness(<Screen fetcher={down} />);

    expect(await lead('Offline.')).toBeInTheDocument();
    expect(screen.getByText(/Rahdar cannot reach the server and keeps trying\./)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Retry now' })).toBeInTheDocument();
    // Said once, in the region built for it, not in the banner.
    await vi.waitFor(() => expect(said()).toBe('Offline.'));
  });

  it('says the time of the data as a clock, and Offline when the server stops answering', async () => {
    let calls = 0;
    const fetcher = () => {
      calls += 1;
      return calls === 1 ? ok() : Promise.reject(new TypeError('Failed to fetch'));
    };
    const qc = makeClient();
    harness(<Screen fetcher={fetcher} />, qc);
    await screen.findByText('ok');

    await act(async () => void (await qc.refetchQueries()));

    expect(await lead('Offline.')).toBeInTheDocument();
    // A clock at the precision an operator reads at a glance; the full time with its offset is in the mark's tooltip.
    expect(screen.getByText(/Showing data from \d\d:\d\d:\d\d\. Rahdar cannot reach the server/)).toBeInTheDocument();
  });

  it("leaves a view's own failed request to the view: no banner, and the mark is not Offline", async () => {
    harness(
      <>
        <Screen fetcher={ok} />
        <Screen id="view" fetcher={refusedByRahdar} />
      </>,
    );
    await screen.findByText('ok');
    await screen.findByText('pending');

    // Rahdar answered the failing request, and the rest of the page is current: Offline would be untrue.
    expect(await screen.findByRole('group', { name: 'Data polling' })).toBeInTheDocument();
    expect(screen.queryByText('Offline.', { selector: 'strong' })).toBeNull();
    expect(screen.queryByRole('button', { name: 'Retry now' })).toBeNull();
    expect(said()).toBe('');
  });

  it('does not call the server unreachable when a proxy fails one view and the page has answered since', async () => {
    // The proxy's 502 comes first; the rest of the page then answers, so the server is plainly there.
    const later = () => new Promise<string>((resolve) => setTimeout(() => resolve('ok'), 20));
    harness(
      <>
        <Screen fetcher={later} />
        <Screen id="view" fetcher={down} />
      </>,
    );
    await screen.findByText('ok');

    expect(await screen.findByRole('group', { name: 'Data polling' })).toBeInTheDocument();
    await vi.waitFor(() => expect(screen.queryByText(/cannot reach the server/)).toBeNull());
    expect(screen.queryByRole('button', { name: 'Retry now' })).toBeNull();
  });

  it('says Offline when every request on the page fails, without claiming the server is unreachable', async () => {
    harness(<Screen fetcher={refusedByRahdar} />);

    expect(await lead('Offline.')).toBeInTheDocument();
    expect(screen.getByText(/Every request on this page is failing\./)).toBeInTheDocument();
    expect(screen.queryByText(/cannot reach the server/)).toBeNull();
    expect(screen.getByRole('button', { name: 'Retry now' })).toBeInTheDocument();
  });

  it('says Reconnecting only after the stream has been down for three seconds', async () => {
    vi.useFakeTimers();
    harness(<Screen fetcher={ok} />);
    await advance(0);

    act(() => publish(stream, 'reconnecting'));
    await advance(RECONNECT_GRACE_MS - 1);
    expect(screen.queryByText('Reconnecting to the live stream.', { selector: 'strong' })).toBeNull();
    expect(said()).toBe('');

    await advance(1);
    expect(screen.getByText('Reconnecting to the live stream.', { selector: 'strong' })).toBeInTheDocument();
    expect(screen.getByText(/Showing data from \d\d:\d\d:\d\d\./)).toBeInTheDocument();
    expect(said()).toBe('Reconnecting to the live stream.');
  });

  it('shows nothing for a drop that mends within two seconds', async () => {
    vi.useFakeTimers();
    harness(<Screen fetcher={ok} />);
    await advance(0);

    act(() => publish(stream, 'reconnecting'));
    await advance(2_000);
    act(() => publish(stream, 'live'));
    await advance(RECONNECT_GRACE_MS * 2);

    expect(screen.queryByText('Reconnecting to the live stream.', { selector: 'strong' })).toBeNull();
    expect(said()).toBe('');
  });

  it('says Paused, and when new data is waiting, and Resume resumes and moves focus to the mark', async () => {
    const { container } = harness(<Screen fetcher={ok} />);
    await screen.findByText('ok');

    act(() => setPollingPaused(true));
    expect(await lead('Paused.')).toBeInTheDocument();
    expect(screen.getByText(/Auto-refresh is off until you resume\./)).toBeInTheDocument();

    act(() => markPendingChange());
    expect(await lead('Paused. New data is available.')).toBeInTheDocument();
    expect(screen.queryByText(/Auto-refresh is off until you resume/)).toBeNull();

    act(() => screen.getByRole('button', { name: 'Resume' }).click());

    expect(isPollingPaused()).toBe(false);
    expect(screen.getByRole('group', { name: /^Data / })).toHaveFocus();
    expect(container).toBeInTheDocument();
  });

  it('puts Paused over Offline: the operator is told what they chose, and Resume shows the truth', async () => {
    harness(<Screen fetcher={down} />);
    await lead('Offline.');

    act(() => setPollingPaused(true));

    expect(await lead('Paused.')).toBeInTheDocument();
    expect(screen.queryByText('Offline.', { selector: 'strong' })).toBeNull();
  });

  it('says each transition once, and the recovery in words', async () => {
    harness(<Screen fetcher={ok} />);
    await screen.findByText('ok');

    act(() => setPollingPaused(true));
    await lead('Paused.');
    await vi.waitFor(() => expect(said()).toBe('Paused.'));

    act(() => setPollingPaused(false));
    // Polling: no stream is mounted in this screen.
    await vi.waitFor(() => expect(said()).toBe('Data updating on an interval.'));
  });

  it('Retry now asks the streams to reconnect and refetches, and is busy until the refetch has settled', async () => {
    let release: (value: string) => void = () => undefined;
    let calls = 0;
    const fetcher = () => {
      calls += 1;
      // The first fetch fails; the retry's waits for the test.
      return calls === 1 ? down() : new Promise<string>((resolve) => (release = resolve));
    };
    harness(<Screen fetcher={fetcher} />);
    const retry = await screen.findByRole('button', { name: 'Retry now' });
    const reconnect = vi.fn();
    const stop = onReconnectNow(reconnect);

    act(() => retry.click());
    stop();
    expect(reconnect).toHaveBeenCalledTimes(1);

    await vi.waitFor(() => expect(calls).toBe(2));
    const busy = screen.getByRole('button', { name: /Retry now/ });
    expect(busy).toHaveAttribute('aria-disabled', 'true');
    expect(busy).toHaveAttribute('aria-busy', 'true');
    // The label stays beside the spinner.
    expect(busy).toHaveTextContent('Retry now');

    await act(async () => release('ok'));
    await vi.waitFor(() => expect(screen.queryByRole('button', { name: 'Retry now' })).toBeNull());
    await vi.waitFor(() => expect(said()).toBe('Data updating on an interval.'));
  });
});
