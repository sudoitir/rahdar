import type { ReactNode } from 'react';
import { createMemoryHistory, createRootRoute, createRouter, RouterProvider } from '@tanstack/react-router';
import { describe, expect, it } from 'vitest';
import { screen } from '@testing-library/react';

import { contentWidth, Frame, renderThemed, settle } from '../../test/browser.tsx';
import { Page } from '../../ui/Page.tsx';
import { LaneRow } from './LaneRow.tsx';
import rows from './LaneRows.module.css';
import table from './LaneTable.module.css';
import { RowName } from './RowName.tsx';
import type { Trouble } from './trouble.ts';
import { TroubleRows } from './TroubleRows.tsx';

/**
 * Whose row it is, at the widths of a 1440 and a 1280 px window: a name of 40 characters never pushes out the cluster it
 * is on, and a cluster's system is read whole.
 */

const NAME = 'payments.eu-central.ledger.postings.v2.a';
const READING = { waiting: 4_800, arriving: null, leaving: null, exit: 'open', tone: 'warning' } as const;

const trouble = (clusterName: string, on?: string): Trouble => ({
  key: clusterName,
  kind: 'subscription',
  name: NAME,
  clusterId: clusterName,
  clusterName,
  tone: 'warning',
  gravity: 3,
  fact: '',
  on,
  lane: {
    reading: READING,
    waiting: 4_800,
    estimate: false,
    growing: 0,
    unattended: true,
    deadLetters: false,
  },
  since: null,
  to: '/clusters/c1/subscriptions',
});

async function show(width: number, children: ReactNode) {
  const root = createRootRoute({
    component: () => (
      <Frame width={width} height={900}>
        <Page>{children}</Page>
      </Frame>
    ),
  });
  const router = createRouter({ routeTree: root, history: createMemoryHistory({ initialEntries: ['/'] }) });
  const view = renderThemed(<RouterProvider router={router as never} />, 'light');
  await screen.findAllByRole('link');
  await settle(() => String(view.container.querySelectorAll('[data-ellipsis]').length));
  return view;
}

/** Whether every letter of `words` is drawn: in one piece, inside every box that clips it. */
function whole(words: string): boolean {
  const element = screen
    .getAllByText(words)
    .map((found) => (found.matches('[data-whole]') ? found.parentElement! : found))
    .at(0)!;
  if (element.querySelector('[data-ellipsis]')) return false;
  const range = document.createRange();
  range.selectNodeContents(element.querySelector('[data-clip]')?.parentElement ?? element);
  const text = range.getBoundingClientRect();
  for (let box = element.parentElement; box && box.tagName !== 'LI'; box = box.parentElement) {
    const edge = box.getBoundingClientRect();
    if (getComputedStyle(box).overflow === 'hidden' && (text.right > edge.right + 1 || text.bottom > edge.bottom + 1))
      return false;
  }
  return text.width > 0;
}

/** The letters of the name that are drawn before its ellipsis, in px. */
const startOf = (container: HTMLElement) =>
  container.querySelector<HTMLElement>('a [data-clip]')!.getBoundingClientRect().width;

describe.each([1440, 1280])('in a window of %i px', (window) => {
  const width = contentWidth(window);

  it.each(['eu-west-artemis', 'ap-south-rabbitmq'])('what needs attention on %s says so', async (cluster) => {
    const { container } = await show(width, <TroubleRows items={[trouble(cluster, 'a.destination')]} />);
    expect(whole(cluster)).toBe(true);
    expect(container.querySelector('a [data-ellipsis]')).not.toBeNull();
    expect(startOf(container)).toBeGreaterThan(40);
    expect(screen.getByRole('link', { name: NAME })).toBeInTheDocument();
    expect(container.querySelector(`.${rows.name}`)).toHaveAttribute('title', `${NAME} ${cluster}, on a.destination`);
  });

  it.each(['eu-west-artemis', 'ap-south-rabbitmq'])('what else waits on %s says so', async (cluster) => {
    const half = (
      <div style={{ inlineSize: (width - 48) / 2 }}>
        <ul className={rows.rows} data-form="channel">
          <LaneRow name={NAME} place={cluster} beside="on a.destination" to="/" reading={READING} roads={false} />
        </ul>
      </div>
    );
    const { container } = await show(width, half);
    expect(whole(cluster)).toBe(true);
    expect(startOf(container)).toBeGreaterThan(20);
  });

  it.each([
    ['eu-west-artemis', 'ActiveMQ Artemis'],
    ['ap-south-rabbitmq', 'RabbitMQ'],
  ])('%s is whole beside its system, %s', async (cluster, system) => {
    await show(
      width,
      <ul className={rows.rows}>
        <li className={table.row}>
          <RowName name={cluster} place={system} to="/" />
        </li>
      </ul>,
    );
    expect(whole(cluster)).toBe(true);
    expect(whole(system)).toBe(true);
  });
});

describe('a name with room', () => {
  it('is whole, with what else there is to say of it', async () => {
    const short = { ...trouble('events', 'orders'), name: 'analytics' };
    const { container } = await show(contentWidth(1440), <TroubleRows items={[short]} />);
    expect(container.querySelector('[data-ellipsis]')).toBeNull();
    expect(whole('events')).toBe(true);
    const rest = container.querySelector<HTMLElement>(`.${rows.rest}`)!.getBoundingClientRect();
    const on = screen.getByText(', on orders').getBoundingClientRect();
    expect(on.bottom).toBeLessThanOrEqual(rest.bottom + 1);
    // The comma stands on the word before it.
    expect(on.left - screen.getByText('events').getBoundingClientRect().right).toBeLessThan(2);
  });
});
