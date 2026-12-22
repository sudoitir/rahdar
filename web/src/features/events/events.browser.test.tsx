import { describe, expect, it } from 'vitest';
import { screen, within } from '@testing-library/react';

import { contentWidth, Frame, renderThemed, settle } from '../../test/browser.tsx';
import { DataTable } from '../../ui/table/index.ts';
import type { BrokerEventView } from './api.ts';
import { eventColumns } from './columns.ts';

/** The grid of events as Chromium lays it out: the sentence that says what happened is read whole. */
const event = (seq: number, over: object = {}): BrokerEventView =>
  ({
    seq,
    type: 'openbroker.message.delivered',
    occurredAt: '2026-12-22T14:21:12Z',
    receivedAt: '2026-12-22T14:21:12Z',
    destination: 'DLQ',
    routingName: 'DLQ',
    props: { count: 1336, from: '2026-12-22T14:21:07Z', to: '2026-12-22T14:21:12Z' },
    ...over,
  }) as BrokerEventView;

const EVENTS = [
  event(1),
  event(2, {
    type: 'openbroker.channel.opened',
    destination: null,
    routingName: null,
    sessionName: 'f9ed2f78',
    props: {},
  }),
];

async function mount(events: BrokerEventView[], remote: boolean, width = 1440) {
  renderThemed(
    <Frame width={contentWidth(width)}>
      <DataTable
        label="Broker events"
        columns={eventColumns('UTC', { remote, summary: true })}
        data={events}
        rowKey={(e) => String(e.seq)}
        empty={null}
      />
    </Frame>,
    'light',
  );
  const grid = await screen.findByRole('grid');
  const heads = within(grid).getAllByRole('columnheader');
  await settle(() => heads.map((h) => h.getBoundingClientRect().width).join());
  return grid;
}

const LONG = 'qa.orders.eu-central.tenant-billing-platform.013';

describe('the events grid', () => {
  it('gives what happened the spare width and cuts none of it', async () => {
    const grid = await mount(EVENTS, false);
    const said = within(grid)
      .getByText(/^1,336 messages, /)
      .closest<HTMLElement>('[role="gridcell"]')!;
    expect(said.scrollWidth).toBeLessThanOrEqual(said.clientWidth);
    for (const cell of within(grid).getAllByRole('gridcell')) {
      expect(cell.getBoundingClientRect().width).toBeLessThanOrEqual(said.getBoundingClientRect().width);
    }
  });

  it('says what happened beside long names in a 1280 px window', async () => {
    const grid = await mount([...EVENTS, event(3, { destination: LONG, routingName: LONG })], true, 1280);
    for (const words of within(grid).getAllByText(/^1,336 messages, /)) {
      const said = words.closest<HTMLElement>('[role="gridcell"]')!;
      expect(said.scrollWidth).toBeLessThanOrEqual(said.clientWidth);
    }
  });

  it('still reads whole beside the addresses of the clients', async () => {
    const grid = await mount([...EVENTS, event(3, { remoteAddress: '10.20.30.40:61616' })], true);
    const said = within(grid)
      .getAllByText(/^1,336 messages, /)[0]!
      .closest<HTMLElement>('[role="gridcell"]')!;
    expect(said.scrollWidth).toBeLessThanOrEqual(said.clientWidth);
  });
});
