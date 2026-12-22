import { afterEach, describe, expect, it } from 'vitest';
import { act, screen, waitFor, within } from '@testing-library/react';
import { Notifications, notifications } from '@mantine/notifications';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { useState } from 'react';

import { paged } from '../../kernel/api/paging.ts';
import { renderWithProviders } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';
import { MapDeadLetter, type MappingPreset } from './MapDeadLetter.tsx';

afterEach(() => act(() => notifications.clean()));

const topic = (name: string) => ({
  nodeId: 'n1',
  nodeName: '1',
  id: `kafka.topic/${name}`,
  kind: 'kafka.topic',
  kindLabel: { singular: 'Topic', plural: 'Topics' },
  name,
  delivery: ['PUBLISH_SUBSCRIBE'],
  subscriptionCount: 0,
  messageCount: 0,
  allowedActions: ['message:produce'],
});

function mockWorld(permissions: string[] = ['*']) {
  server.use(
    http.get('*/api/v1/auth/me', () =>
      HttpResponse.json({
        id: 'u1',
        username: 'op',
        mustChangePassword: false,
        grants: [{ scopeType: 'GLOBAL', scopeId: null, permissions }],
      }),
    ),
    http.get('*/api/v1/clusters/k1/destinations', () =>
      HttpResponse.json(paged([topic('orders'), topic('orders.dlt'), topic('audit-failures')])),
    ),
  );
}

/** The form with a button that stands in for "Edit origins" on a row. */
function Harness({ preset }: Readonly<{ preset?: MappingPreset }>) {
  const [current, setCurrent] = useState<MappingPreset | null>(null);
  return (
    <>
      <Notifications />
      <button type="button" onClick={() => setCurrent(preset ?? null)}>
        Fill the form
      </button>
      <MapDeadLetter clusterId="k1" preset={current} />
    </>
  );
}

const form = () => screen.findByRole('form', { name: 'Add a dead-letter topic' });

async function pick(user: ReturnType<typeof userEvent.setup>, f: HTMLElement, label: RegExp | string, option: string) {
  await user.click(within(f).getByLabelText(label));
  await user.click(await screen.findByRole('option', { name: option }));
}

describe('the add-a-dead-letter-topic form', () => {
  it('adds a topic with no origins and says it was added', async () => {
    mockWorld();
    const bodies: unknown[] = [];
    server.use(
      http.put('*/api/v1/clusters/k1/dead-letters/mappings', async ({ request }) => {
        bodies.push(await request.json());
        return HttpResponse.json({
          id: 'm1',
          deadLetter: 'kafka.topic/audit-failures',
          origins: [],
          redrivenThrough: [],
          createdBy: 'op',
          createdAt: '2026-12-05T10:00:00Z',
        });
      }),
    );
    const user = userEvent.setup();
    renderWithProviders(<Harness />);
    const f = await form();

    await pick(user, f, /Dead-letter topic/, 'audit-failures');
    await user.click(within(f).getByRole('button', { name: 'Add dead-letter topic' }));

    await waitFor(() => expect(bodies).toEqual([{ deadLetter: 'kafka.topic/audit-failures', origins: [] }]));
    expect(await screen.findByText(/Added dead-letter topic audit-failures/)).toBeInTheDocument();
    // The picker is empty again: it does not go on showing the topic just added as if it were chosen.
    expect(within(f).getByLabelText(/Dead-letter topic/)).toHaveValue('');
  });

  it('puts the own-origin message on the origins field', async () => {
    mockWorld();
    const user = userEvent.setup();
    renderWithProviders(<Harness />);
    const f = await form();

    await pick(user, f, /Dead-letter topic/, 'orders.dlt');
    await pick(user, f, /Origin topics/, 'orders.dlt');
    await user.click(within(f).getByRole('button', { name: 'Add dead-letter topic' }));

    expect(await within(f).findByText(/cannot be its own origin/)).toBeInTheDocument();
    expect(within(f).getByLabelText(/Origin topics/)).toBeInvalid();
  });

  it('says Save origins, and focuses the origins, when it was filled to edit a mapping', async () => {
    mockWorld();
    const user = userEvent.setup();
    renderWithProviders(
      <Harness
        preset={{
          values: { deadLetter: 'kafka.topic/orders.dlt', origins: ['kafka.topic/orders'] },
          mode: 'edit',
          focus: 'origins',
          at: 1,
        }}
      />,
    );
    const f = await form();
    expect(within(f).getByRole('button', { name: 'Add dead-letter topic' })).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Fill the form' }));

    expect(await within(f).findByRole('button', { name: 'Save origins' })).toBeInTheDocument();
    await waitFor(() => expect(within(f).getByLabelText(/Origin topics/)).toHaveFocus());
  });

  it("puts the server's field error beside its field", async () => {
    mockWorld();
    server.use(
      http.put('*/api/v1/clusters/k1/dead-letters/mappings', () =>
        HttpResponse.json(
          {
            type: 'https://rahdar.dev/problems/unknown-topic',
            title: 'Unknown topic',
            status: 400,
            detail: 'A topic does not exist.',
            code: 'unknown-topic',
            errors: [{ field: 'deadLetter', message: 'Topic orders.dlt does not exist on this cluster.' }],
          },
          { status: 400 },
        ),
      ),
    );
    const user = userEvent.setup();
    renderWithProviders(<Harness />);
    const f = await form();

    await pick(user, f, /Dead-letter topic/, 'orders.dlt');
    await user.click(within(f).getByRole('button', { name: 'Add dead-letter topic' }));

    expect(await within(f).findByText('Topic orders.dlt does not exist on this cluster.')).toBeInTheDocument();
  });

  it('says a mapping waits for approval, and clears the form instead of showing an error', async () => {
    mockWorld();
    server.use(
      http.put('*/api/v1/clusters/k1/dead-letters/mappings', () =>
        HttpResponse.json(
          { heldOperation: { id: 'h-1', summary: 'Map dead-letter topic audit-failures' } },
          { status: 202, headers: { 'X-Rahdar-Held-Operation': 'h-1' } },
        ),
      ),
    );
    const user = userEvent.setup();
    renderWithProviders(<Harness />);
    const f = await form();

    await pick(user, f, /Dead-letter topic/, 'audit-failures');
    await user.click(within(f).getByRole('button', { name: 'Add dead-letter topic' }));

    expect(await screen.findByText(/audit-failures waits for a second person/)).toBeInTheDocument();
    expect(within(f).getByLabelText(/Dead-letter topic/)).toHaveValue('');
    expect(within(f).queryByText(/Nothing was added/)).not.toBeInTheDocument();
  });
});
