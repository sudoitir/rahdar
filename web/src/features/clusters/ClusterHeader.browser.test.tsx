import { Suspense, useMemo, useState } from 'react';
import { afterAll, beforeAll, describe, expect, it } from 'vitest';
import { onlineManager, QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { createMemoryHistory, createRootRoute, createRouter, RouterProvider } from '@tanstack/react-router';
import { screen } from '@testing-library/react';

import { ledger } from '../../test/features.ts';
import { Frame, renderThemed, settle } from '../../test/browser.tsx';
import { PageHeader } from '../../ui/PageHeader.tsx';
import { PageStatus } from '../../ui/PageTrail.ts';
import { keys } from './api.ts';
import { ClusterHeader } from './ClusterHeader.tsx';

/** What is wrong with a cluster, on the title's line, laid out by Chromium: every word of it is in sight. */
beforeAll(() => onlineManager.setOnline(false));
afterAll(() => onlineManager.setOnline(true));

function Screen({ width }: Readonly<{ width: number }>) {
  const [host, setHost] = useState<HTMLElement | null>(null);
  const status = useMemo(() => ({ host, setHost }), [host]);
  return (
    <Frame width={width}>
      <PageStatus value={status}>
        <Suspense>
          <ClusterHeader clusterId="c1" />
          <PageHeader
            title="Subscriptions"
            meta={<span>Every node</span>}
            actions={
              <>
                <button type="button">Search messages</button>
                <button type="button">New subscription</button>
              </>
            }
          />
        </Suspense>
      </PageStatus>
    </Frame>
  );
}

async function mount(width: number, notes: string[]) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false, staleTime: Infinity } } });
  client.setQueryData(keys.detail('c1'), {
    id: 'c1',
    name: 'payments',
    topology: { nodes: [{ endpoints: [{ lastErrorKind: 'UNREACHABLE' }] }] },
    health: { level: 'DEGRADED', splitBrain: 'NONE', notes, credentialRejections: [] },
    features: ledger(),
  } as never);
  const router = createRouter({
    routeTree: createRootRoute({ component: () => <Screen width={width} /> }),
    history: createMemoryHistory({ initialEntries: ['/clusters/c1/subscriptions'] }),
  });
  renderThemed(
    <QueryClientProvider client={client}>
      <RouterProvider router={router} />
    </QueryClientProvider>,
    'light',
  );
  const link = await screen.findByRole('link', { name: /payments-b2/ });
  await settle(() => JSON.stringify(link.getBoundingClientRect()));
  return link;
}

/** The narrowest box around the words themselves, whatever the element they are in shows of them. */
function wordsOf(element: Element): DOMRect {
  const range = document.createRange();
  range.selectNodeContents(element);
  return range.getBoundingClientRect();
}

const ONE = ['payments-b2 is unreachable.'];
const THREE = [
  'payments-b2 has not answered for 7 min.',
  'payments-a1 and payments-b1 disagree on the replication state of their pair.',
  'The brokers rejected the management account on every node.',
];

describe('what is wrong with the cluster, on the title line', () => {
  // 280 is less than its own basis; 600 is what a 720 px window (200% zoom) leaves a page; 1000 is an ordinary one.
  it.each([
    [280, ONE],
    [600, ONE],
    [600, THREE],
    [1000, THREE],
  ])('shows every word in %i px', async (width, notes) => {
    const link = await mount(width, notes);
    const frame = link.closest('div[style]')!.getBoundingClientRect();
    const box = link.getBoundingClientRect();
    const words = wordsOf(link);

    expect(getComputedStyle(link).textOverflow).toBe('clip');
    expect(words.right).toBeLessThanOrEqual(box.right + 0.5);
    expect(words.bottom).toBeLessThanOrEqual(box.bottom + 0.5);
    expect(box.right).toBeLessThanOrEqual(frame.right + 0.5);
    for (const note of notes) expect(link).toHaveTextContent(note.replace(/\.$/, ''));
  });
});
