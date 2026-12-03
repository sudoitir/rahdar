import { afterEach, describe, expect, it } from 'vitest';
import { http, HttpResponse } from 'msw';
import { act, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Notifications, notifications } from '@mantine/notifications';
import { useState } from 'react';

import { renderWithProviders } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';
import { holdButton, holdByKeyboard } from '../../test/hold.ts';
import { KAFKA_KINDS, KAFKA_SYSTEM } from '../../test/wire.ts';
import { ProduceRecord } from './ProduceRecord.tsx';

afterEach(() => act(() => notifications.clean()));

const AVAILABLE = { status: 'AVAILABLE', reason: 'ok', brokerXmlSnippet: null };
const BASE = '*/api/v1/clusters/k1/resources/kafka.topic/orders/messages/produce';

function signedIn(bindings: object[] = []) {
  server.use(
    http.get('*/api/v1/auth/me', () =>
      HttpResponse.json({
        id: 'u1',
        username: 'op',
        mustChangePassword: false,
        grants: [{ scopeType: 'GLOBAL', scopeId: null, permissions: ['*'] }],
      }),
    ),
    http.get('*/api/v1/clusters/k1', () =>
      HttpResponse.json({
        id: 'k1',
        name: 'events',
        description: null,
        system: KAFKA_SYSTEM,
        topology: { clusterId: 'k1', nodes: [] },
        kinds: KAFKA_KINDS,
        capabilities: {
          managementRead: AVAILABLE,
          managementWrite: AVAILABLE,
          notifications: AVAILABLE,
          messageIo: AVAILABLE,
        },
        health: {
          clusterId: 'k1',
          level: 'OK',
          liveEndpointNames: [],
          splitBrain: 'NONE',
          replicationBehind: false,
          notes: [],
        },
      }),
    ),
    http.get('*/api/v1/clusters/k1/kafka/schemas/bindings', () => HttpResponse.json({ items: bindings })),
  );
}

const side = (over: object = {}) => ({
  bytes: 5,
  encoding: 'TEXT',
  subject: null,
  version: null,
  schemaId: null,
  messageName: null,
  validated: true,
  ...over,
});

const previewBody = (over: object = {}) => ({
  topic: 'orders',
  partitions: 12,
  partition: { rule: 'KEY_HASH', partition: null },
  key: side({ encoding: 'NONE', bytes: 0 }),
  value: side({ bytes: 340, encoding: 'REGISTRY', subject: 'orders-value', version: 4, schemaId: 17 }),
  headers: 2,
  etag: 'e1',
  warnings: [],
  ...over,
});

function mount() {
  return renderWithProviders(
    <>
      <Notifications />
      <ProduceRecord clusterId="k1" subscriptionName="orders" topicId="kafka.topic/orders" opened onClose={() => {}} />
    </>,
  );
}

const valueField = () => screen.getByRole('textbox', { name: 'Value content' });
const hold = () => screen.getByRole('button', { name: 'Produce 1 record to orders' });

describe('ProduceRecord', () => {
  it('says what is wrong beside the field and sends nothing when the record is not valid', async () => {
    signedIn();
    let calls = 0;
    server.use(http.post(`${BASE}/preview`, () => (calls++, HttpResponse.json(previewBody()))));
    const user = userEvent.setup();
    mount();
    await user.click(screen.getByRole('button', { name: 'Add header' }));
    await user.click(screen.getByRole('button', { name: 'Preview' }));
    expect(screen.getByText('Name the header, or remove the row.')).toBeInTheDocument();
    expect(calls).toBe(0);
  });

  it('keeps the confirm disabled, with its reason, until the record is previewed, then states the preview', async () => {
    signedIn();
    server.use(http.post(`${BASE}/preview`, () => HttpResponse.json(previewBody())));
    const user = userEvent.setup();
    mount();
    expect(hold()).toBeDisabled();
    expect(hold()).toHaveAccessibleDescription(/Preview the record first/);
    await user.type(valueField(), 'hello');
    await user.click(screen.getByRole('button', { name: 'Preview' }));

    const preview = await screen.findByRole('group', { name: 'Record preview' });
    expect(within(preview).getByText('Chosen by the hash of the key, among 12 partitions')).toBeInTheDocument();
    expect(within(preview).getByText('No key')).toBeInTheDocument();
    expect(
      within(preview).getByText(
        /340 bytes encoded against orders-value v4, schema id 17, validated against orders-value v4/,
      ),
    ).toBeInTheDocument();
    expect(hold()).toBeEnabled();
  });

  it('clears the preview when a field is edited, so it must be previewed again', async () => {
    signedIn();
    server.use(http.post(`${BASE}/preview`, () => HttpResponse.json(previewBody())));
    const user = userEvent.setup();
    mount();
    await user.type(valueField(), 'a');
    await user.click(screen.getByRole('button', { name: 'Preview' }));
    await screen.findByRole('group', { name: 'Record preview' });
    await user.type(valueField(), 'b');
    expect(screen.queryByRole('group', { name: 'Record preview' })).not.toBeInTheDocument();
    expect(hold()).toBeDisabled();
  });

  it('does nothing on a click and produces once on a hold, and says where the record landed', async () => {
    signedIn();
    const bodies: unknown[] = [];
    server.use(
      http.post(`${BASE}/preview`, () => HttpResponse.json(previewBody())),
      http.post(BASE, async ({ request }) => {
        bodies.push(await request.json());
        return HttpResponse.json({ reported: true, partition: 3, offset: 42 });
      }),
    );
    const user = userEvent.setup();
    mount();
    await user.type(valueField(), 'hello');
    await user.click(screen.getByRole('button', { name: 'Preview' }));
    await screen.findByRole('group', { name: 'Record preview' });

    await user.click(hold());
    expect(bodies).toHaveLength(0);
    await holdButton(hold());
    await waitFor(() => expect(bodies).toHaveLength(1));
    expect(bodies[0]).toMatchObject({
      etag: 'e1',
      value: { encoding: 'TEXT', content: 'hello' },
      key: { encoding: 'NONE' },
    });
    expect((await screen.findAllByText('Produced to partition 3 at offset 42')).length).toBeGreaterThan(0);
  });

  it('says the offset was not reported when the broker did not report it', async () => {
    signedIn();
    server.use(
      http.post(`${BASE}/preview`, () => HttpResponse.json(previewBody())),
      http.post(BASE, () => HttpResponse.json({ reported: false })),
    );
    const user = userEvent.setup();
    mount();
    await user.type(valueField(), 'x');
    await user.click(screen.getByRole('button', { name: 'Preview' }));
    await screen.findByRole('group', { name: 'Record preview' });
    await holdByKeyboard(hold());
    expect((await screen.findAllByText(/accepted, offset not reported/)).length).toBeGreaterThan(0);
  });

  it('says a send the broker never confirmed is in doubt and what to check', async () => {
    signedIn();
    server.use(
      http.post(`${BASE}/preview`, () => HttpResponse.json(previewBody())),
      http.post(BASE, () =>
        HttpResponse.json({ inDoubt: true, detail: 'No confirmation came back.', node: 'n' }, { status: 202 }),
      ),
    );
    const user = userEvent.setup();
    mount();
    await user.type(valueField(), 'x');
    await user.click(screen.getByRole('button', { name: 'Preview' }));
    await screen.findByRole('group', { name: 'Record preview' });
    await holdButton(hold());
    expect(await screen.findByText('No confirmation came back.')).toBeInTheDocument();
    expect(screen.getByText(/Check the topic's latest offsets before producing again/)).toBeInTheDocument();
  });

  it('refuses a stale preview, says so, and offers to preview again', async () => {
    signedIn();
    let previews = 0;
    server.use(
      http.post(`${BASE}/preview`, () => (previews++, HttpResponse.json(previewBody({ etag: `e${previews}` })))),
      http.post(BASE, () =>
        HttpResponse.json({ type: 'https://x/problems/stale-preview', title: 'Stale', status: 412 }, { status: 412 }),
      ),
    );
    const user = userEvent.setup();
    mount();
    await user.type(valueField(), 'x');
    await user.click(screen.getByRole('button', { name: 'Preview' }));
    await screen.findByRole('group', { name: 'Record preview' });
    await holdButton(hold());
    expect(await screen.findByText('The preview is out of date')).toBeInTheDocument();
    expect(screen.queryByRole('group', { name: 'Record preview' })).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Preview again' }));
    expect(await screen.findByRole('group', { name: 'Record preview' })).toBeInTheDocument();
    expect(previews).toBe(2);
  });

  it('says a held record waits for approval', async () => {
    signedIn();
    server.use(
      http.post(`${BASE}/preview`, () => HttpResponse.json(previewBody())),
      http.post(BASE, () =>
        HttpResponse.json(
          {
            outcome: 'held',
            heldOperation: {
              id: '5e6f1c2e-0000-4000-8000-000000000001',
              summary: 'Produce a record to orders',
              expiresAt: '2026-12-10T00:00:00Z',
              link: '/api/v1/held-operations/5e6f1c2e-0000-4000-8000-000000000001',
            },
          },
          { status: 202, headers: { 'X-Rahdar-Held-Operation': '5e6f1c2e-0000-4000-8000-000000000001' } },
        ),
      ),
    );
    const user = userEvent.setup();
    mount();
    await user.type(valueField(), 'x');
    await user.click(screen.getByRole('button', { name: 'Preview' }));
    await screen.findByRole('group', { name: 'Record preview' });
    await holdButton(hold());
    expect(await screen.findByText('Sent for approval')).toBeInTheDocument();
  });

  it('puts an invalid-record message beside the field it names', async () => {
    signedIn();
    server.use(
      http.post(`${BASE}/preview`, () =>
        HttpResponse.json(
          {
            type: 'https://x/problems/invalid-record',
            title: 'Invalid record',
            status: 400,
            errors: [{ field: 'value.content', message: 'The value does not match schema orders-value v4.' }],
          },
          { status: 400 },
        ),
      ),
    );
    const user = userEvent.setup();
    mount();
    await user.type(valueField(), 'x');
    await user.click(screen.getByRole('button', { name: 'Preview' }));
    await waitFor(() => expect(valueField()).toBeInvalid());
    expect(valueField()).toHaveAccessibleDescription(/does not match schema orders-value v4/);
  });

  it('offers Registry only for a side with a bound schema, and says when there is none', async () => {
    signedIn([{ topic: 'orders', side: 'value', serde: 'avro' }]);
    const user = userEvent.setup();
    mount();
    await user.click(await screen.findByRole('combobox', { name: 'Key encoding' }));
    expect(screen.getByRole('option', { name: 'Registry (no schema bound)' })).toHaveAttribute(
      'data-combobox-disabled',
    );
    await user.keyboard('{Escape}');
    await waitFor(async () => {
      await user.click(screen.getByRole('combobox', { name: 'Value encoding' }));
      expect(screen.getByRole('option', { name: 'Registry (avro)' })).not.toHaveAttribute('data-combobox-disabled');
    });
  });

  it('is operable by keyboard alone: focus enters the dialog, Escape dismisses it, focus returns to the trigger', async () => {
    signedIn();
    function Harness() {
      const [open, setOpen] = useState(false);
      return (
        <>
          <button onClick={() => setOpen(true)}>Produce</button>
          <ProduceRecord
            clusterId="k1"
            subscriptionName="orders"
            topicId="kafka.topic/orders"
            opened={open}
            onClose={() => setOpen(false)}
          />
        </>
      );
    }
    const user = userEvent.setup();
    renderWithProviders(<Harness />);
    const trigger = screen.getByRole('button', { name: 'Produce' });
    trigger.focus();
    await user.keyboard('{Enter}');
    const dialog = await screen.findByRole('dialog', { name: 'Produce to orders' });
    await waitFor(() => expect(dialog).toContainElement(document.activeElement as HTMLElement));
    await user.keyboard('{Escape}');
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    await waitFor(() => expect(trigger).toHaveFocus());
  });
});
