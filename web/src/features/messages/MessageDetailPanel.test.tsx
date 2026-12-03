import { describe, expect, it, vi } from 'vitest';
import { http, HttpResponse } from 'msw';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { renderWithProviders } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';
import { MessageDetailPanel } from './MessageDetailPanel.tsx';
import * as downloads from '../../ui/download.ts';

function detail(over: Record<string, unknown> = {}) {
  return {
    position: '146',
    type: 3,
    durable: true,
    priority: 0,
    timestamp: 1788501365987,
    expiration: 0,
    size: 8184,
    groupId: null,
    correlationId: null,
    userId: null,
    body: 'PPPPP',
    bodyEncoding: 'TEXT',
    contentType: null,
    bodyTruncated: false,
    observedLimitBytes: null,
    node: '11111111-1111-1111-1111-111111111111',
    stringProperties: { orderId: 'BIG-1' },
    intProperties: {},
    longProperties: {},
    doubleProperties: {},
    booleanProperties: {},
    redactions: [],
    withheld: [],
    ...over,
  };
}

function mockDetail(body: Record<string, unknown>) {
  server.use(http.get('*/api/v1/clusters/:c/resources/artemis.queue/:q/messages/:id', () => HttpResponse.json(body)));
}

describe('MessageDetailPanel', () => {
  const base = {
    clusterId: 'c1',
    subscriptionName: 'PHASE3.SRC',
    onClose: () => {},
  };

  it('labels a masked property in words and explains a withheld body instead of dumping it', async () => {
    mockDetail(
      detail({
        stringProperties: { contact: '[redacted email]' },
        body: null,
        bodyEncoding: 'BASE64',
        redactions: [
          { location: 'PROPERTY', path: 'contact', dataClass: 'EMAIL', label: 'email', action: 'REDACT', clear: false },
        ],
        withheld: [
          { location: 'BODY', reason: 'Binary body cannot be classified, so it is withheld.', settingKey: null },
        ],
      }),
    );
    renderWithProviders(<MessageDetailPanel {...base} messageId="146" />);

    expect(await screen.findByText('[redacted email]')).toBeInTheDocument();
    expect(screen.getByText('Masked: email')).toBeInTheDocument();
    expect(screen.getByText('Body withheld')).toBeInTheDocument();
    expect(screen.getByText('Binary body cannot be classified, so it is withheld.')).toBeInTheDocument();
    expect(screen.queryByText(/00000000/)).not.toBeInTheDocument();
  });

  it('shows a decoded record first and keeps the raw bytes behind a disclosure', async () => {
    mockDetail(
      detail({
        decoded: {
          type: 'AVRO',
          schemaId: 7,
          subject: 'orders-value',
          record: { sku: 'A-1' },
          reason: null,
          serialized: '{"sku":"A-1"}',
          paths: { sku: 'A-1' },
        },
      }),
    );
    const user = userEvent.setup();
    renderWithProviders(<MessageDetailPanel {...base} messageId="146" />);

    expect(await screen.findByRole('heading', { name: 'Record' })).toBeInTheDocument();
    expect(screen.getByText('sku')).toBeInTheDocument();
    const raw = screen.getByRole('button', { name: 'Show raw bytes' });
    expect(raw).toHaveAttribute('aria-expanded', 'false');
    await user.click(raw);
    expect(screen.getByRole('button', { name: 'Hide raw bytes' })).toHaveAttribute('aria-expanded', 'true');
    expect(screen.getByText('PPPPP')).toBeInTheDocument();
  });

  it('shows a decoded key beside the record', async () => {
    mockDetail(
      detail({
        decoded: { type: 'AVRO', schemaId: 7, subject: 'orders-value', record: { sku: 'A-1' } },
        decodedKey: { type: 'AVRO', schemaId: 9, subject: 'orders-key', record: { id: 1 } },
      }),
    );
    renderWithProviders(<MessageDetailPanel {...base} messageId="146" />);

    expect(await screen.findByRole('heading', { name: 'Key record' })).toBeInTheDocument();
    expect(screen.getByText('orders-key')).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: 'Record' })).toBeInTheDocument();
  });

  it('shows an undecoded key with the reason, and does not treat a plain key as a failure', async () => {
    mockDetail(
      detail({
        decodedKey: { reason: 'schema-not-found' },
        decoded: { reason: 'truncated', serialized: null, record: null },
        body: 'PPPPP',
      }),
    );
    renderWithProviders(<MessageDetailPanel {...base} messageId="146" />);

    expect(await screen.findByText('This key was not decoded')).toBeInTheDocument();
    expect(screen.getByText('The registry does not hold the schema id this payload names.')).toBeInTheDocument();
    expect(screen.getByText('The body was cut short of its schema, so it was not decoded.')).toBeInTheDocument();
    expect(screen.getByText('PPPPP')).toBeInTheDocument();
    expect(screen.queryByRole('heading', { name: 'Record' })).not.toBeInTheDocument();
  });

  it('does not call a key with no schema id a failure', async () => {
    mockDetail(detail({ decodedKey: { reason: 'no-schema-id' }, body: 'PPPPP' }));
    renderWithProviders(<MessageDetailPanel {...base} messageId="146" />);

    expect(await screen.findByText('String properties')).toBeInTheDocument();
    expect(screen.queryByText('This key was not decoded')).not.toBeInTheDocument();
    expect(screen.getByText('PPPPP')).toBeInTheDocument();
  });

  it('downloads a text body as a text file, not as base64', async () => {
    const user = userEvent.setup();
    const spy = vi.spyOn(downloads, 'download').mockImplementation(() => {});
    mockDetail(detail({ body: '{"sku":"A-1"}', bodyEncoding: 'TEXT' }));
    renderWithProviders(<MessageDetailPanel {...base} messageId="146" />);

    await user.click(await screen.findByRole('button', { name: 'Download' }));
    const [name, body] = spy.mock.calls[0];
    expect(name).toBe('message-146.json');
    expect(body).toBe('{"sku":"A-1"}');
    spy.mockRestore();
  });

  it('shows an undecoded payload as bytes with the reason, never an empty record', async () => {
    mockDetail(detail({ body: 'PPPPP', decoded: { reason: 'no-schema-id' } }));
    renderWithProviders(<MessageDetailPanel {...base} messageId="146" />);

    expect(await screen.findByText('This payload was not decoded')).toBeInTheDocument();
    expect(screen.getByText(/does not start with a schema id/)).toBeInTheDocument();
    expect(screen.getByText('PPPPP')).toBeInTheDocument();
    expect(screen.queryByRole('heading', { name: 'Record' })).not.toBeInTheDocument();
    expect(screen.queryByText('{}')).not.toBeInTheDocument();
    expect(screen.queryByText('The body is an empty object or array.')).not.toBeInTheDocument();
  });

  it('shows the truncation banner with the broker.xml snippet when bodyTruncated', async () => {
    mockDetail(detail({ bodyTruncated: true, observedLimitBytes: 256 }));
    renderWithProviders(<MessageDetailPanel {...base} messageId="146" />);

    expect(await screen.findByText('This message is truncated')).toBeInTheDocument();
    expect(screen.getAllByText(/management-message-attribute-size-limit/).length).toBeGreaterThan(0);
    expect(screen.getByText(/connect the Core client/)).toBeInTheDocument();
  });

  it('dumps a binary body as bytes, never as text', async () => {
    mockDetail(detail({ bodyEncoding: 'BASE64', body: 'AQIDBA==' }));
    renderWithProviders(<MessageDetailPanel {...base} messageId="146" />);

    expect(await screen.findByText('binary')).toBeInTheDocument();
    // A hex + ASCII dump of the four bytes, not a TextDecoder'd rendering of them.
    expect(screen.getByText(/00000000 01 02 03 04/)).toBeInTheDocument();
  });

  it('names a recognised binary container rather than calling it plain binary', async () => {
    // gzip magic bytes 1f 8b, base64-encoded.
    mockDetail(detail({ bodyEncoding: 'BASE64', body: 'H4sIAAAAAAAA' }));
    renderWithProviders(<MessageDetailPanel {...base} messageId="146" />);

    expect(await screen.findByText('binary · gzip')).toBeInTheDocument();
  });

  it('a truncated JSON body reports truncation, not a malformed payload', async () => {
    mockDetail(detail({ bodyTruncated: true, body: '{"orders":[{"id":1},{"id":2' }));
    renderWithProviders(<MessageDetailPanel {...base} messageId="146" />);

    expect(await screen.findByText(/the broker truncated this body/i)).toBeInTheDocument();
  });

  it('formats a JSON body and offers the raw view', async () => {
    mockDetail(detail({ body: '{"b":2,"a":1}' }));
    renderWithProviders(<MessageDetailPanel {...base} messageId="146" />);

    expect(await screen.findByText('JSON')).toBeInTheDocument();
    expect(screen.getByText('Formatted')).toBeInTheDocument();
    expect(screen.getByText('Raw')).toBeInTheDocument();
  });

  it('does not show the truncation banner for a whole message', async () => {
    mockDetail(detail({ bodyTruncated: false }));
    renderWithProviders(<MessageDetailPanel {...base} messageId="146" />);

    expect(await screen.findByText('String properties')).toBeInTheDocument();
    expect(screen.queryByText('This message is truncated')).not.toBeInTheDocument();
  });

  it('shows JSON a producer sent as bytes as JSON, without saying anything about bytes', async () => {
    mockDetail(detail({ type: 4, body: '{"status":"FAILED"}', bodyCompression: 'gzip' }));
    renderWithProviders(<MessageDetailPanel {...base} messageId="146" />);

    expect(await screen.findByText('JSON · gzip')).toBeInTheDocument();
    expect(screen.getByText('bytes')).toBeInTheDocument();
    expect(screen.queryByText(/decod|Shown as bytes|Core client returned/i)).not.toBeInTheDocument();
  });

  it('browses a JSON body as a tree and copies a field path for the SQL console', async () => {
    const user = userEvent.setup();
    mockDetail(detail({ body: '{"order":{"id":4471,"lines":[{"sku":"acme-1"}]},"status":"FAILED"}' }));
    renderWithProviders(<MessageDetailPanel {...base} messageId="146" />);

    await user.click(await screen.findByRole('radio', { name: 'Tree' }));
    const tree = screen.getByRole('tree', { name: 'Message body' });
    expect(within(tree).getByText('{2}')).toBeInTheDocument();
    expect(within(tree).queryByText('id')).not.toBeInTheDocument();

    await user.click(within(tree).getByText('order'));
    expect(within(tree).getByText('id')).toBeInTheDocument();

    await user.click(within(tree).getByText('id'));
    expect(screen.getByText("body->>'order.id'")).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Copy path' })).toBeInTheDocument();
  });

  it('filters the tree by key or value and opens the path to each match', async () => {
    const user = userEvent.setup();
    mockDetail(detail({ body: '{"order":{"lines":[{"sku":"acme-1"}]},"status":"FAILED"}' }));
    renderWithProviders(<MessageDetailPanel {...base} messageId="146" />);

    await user.click(await screen.findByRole('radio', { name: 'Tree' }));
    await user.type(screen.getByLabelText('Filter keys and values'), 'acme');

    const tree = screen.getByRole('tree', { name: 'Message body' });
    expect(within(tree).getByText('"acme-1"')).toBeInTheDocument();
    expect(within(tree).queryByText('status')).not.toBeInTheDocument();
  });

  it('renders keys and values as text, never as markup', async () => {
    const user = userEvent.setup();
    mockDetail(detail({ body: '{"<img src=x onerror=alert(1)>":"<b>bold</b>"}' }));
    renderWithProviders(<MessageDetailPanel {...base} messageId="146" />);

    await user.click(await screen.findByRole('radio', { name: 'Tree' }));
    expect(screen.getByText('<img src=x onerror=alert(1)>')).toBeInTheDocument();
    expect(screen.getByText('"<b>bold</b>"')).toBeInTheDocument();
    expect(document.querySelector('img[src="x"]')).toBeNull();
  });

  it('offers no tree for a body that is not JSON', async () => {
    mockDetail(detail({ body: '<a><b/></a>' }));
    renderWithProviders(<MessageDetailPanel {...base} messageId="146" />);

    expect(await screen.findByRole('radio', { name: 'Formatted' })).toBeInTheDocument();
    expect(screen.queryByRole('radio', { name: 'Tree' })).not.toBeInTheDocument();
  });

  it('downloads a binary body as its bytes, not as base64', async () => {
    const user = userEvent.setup();
    const spy = vi.spyOn(downloads, 'download').mockImplementation(() => {});
    mockDetail(detail({ bodyEncoding: 'BASE64', body: 'AQIDBA==' }));
    renderWithProviders(<MessageDetailPanel {...base} messageId="146" />);

    await user.click(await screen.findByRole('button', { name: 'Download' }));

    const [name, blob] = spy.mock.calls[0];
    expect(name).toBe('message-146.bin');
    expect(new Uint8Array(await (blob as Blob).arrayBuffer())).toEqual(new Uint8Array([1, 2, 3, 4]));
    spy.mockRestore();
  });

  it('states what the message is and its headers as terms and values, and its properties by type under their own headings', async () => {
    mockDetail(
      detail({
        groupId: 'g-1',
        stringProperties: { orderId: 'BIG-1' },
        intProperties: { retries: 3 },
      }),
    );
    renderWithProviders(<MessageDetailPanel {...base} messageId="146" />);

    expect(await screen.findByRole('heading', { level: 3, name: 'Headers' })).toBeInTheDocument();
    const headers = screen.getByRole('group', { name: 'Message headers' });
    expect(within(headers).getByText('durable')).toBeInTheDocument();
    expect(within(headers).getByText('8184 bytes')).toBeInTheDocument();
    expect(within(headers).getByText('never')).toBeInTheDocument();
    expect(within(headers).getByText('g-1')).toBeInTheDocument();

    const strings = screen.getByRole('group', { name: 'String properties' });
    expect(within(strings).getByText('orderId')).toBeInTheDocument();
    expect(within(strings).getByText('BIG-1')).toBeInTheDocument();
    expect(within(screen.getByRole('group', { name: 'Integer properties' })).getByText('retries')).toBeInTheDocument();
    expect(screen.queryByRole('heading', { name: 'Long properties' })).not.toBeInTheDocument();
    expect(screen.getByRole('heading', { level: 3, name: 'Body' })).toBeInTheDocument();
  });

  it("lists a log record's headers with how each is written and which one is masked", async () => {
    mockDetail(
      detail({
        headers: [
          { name: 'tenant', value: 'eu', encoding: 'TEXT', masked: false },
          { name: 'trace', value: 'AQID', encoding: 'BASE64', masked: false },
          { name: 'token', value: '[masked]', encoding: 'TEXT', masked: true },
        ],
      }),
    );
    renderWithProviders(<MessageDetailPanel {...base} messageId="146" />);

    const headers = await screen.findByRole('group', { name: 'Record headers' });
    expect(within(headers).getByText('tenant')).toBeInTheDocument();
    expect(within(headers).getByText('eu')).toBeInTheDocument();
    expect(within(headers).getByText('Base64')).toBeInTheDocument();
    expect(within(headers).getAllByText('Text')).toHaveLength(2);
    expect(within(headers).getByText('Masked')).toBeInTheDocument();
  });

  it('shows a masked record key as masked, beside its marker', async () => {
    mockDetail(
      detail({
        key: '[masked]',
        keyEncoding: 'TEXT',
        headers: [],
        redactions: [
          { location: 'HEADER', path: 'key', dataClass: 'EMAIL', label: 'email', action: 'REDACT', clear: false },
        ],
      }),
    );
    renderWithProviders(<MessageDetailPanel {...base} messageId="146" />);
    const envelope = await screen.findByRole('group', { name: 'Message headers' });
    expect(within(envelope).getByText('Key')).toBeInTheDocument();
    expect(within(envelope).getByText('[masked]')).toBeInTheDocument();
    expect(within(envelope).getByText('Masked: email')).toBeInTheDocument();
  });

  it('says only what a log record has: no type, priority or expiry', async () => {
    mockDetail(
      detail({
        node: null,
        type: null,
        durable: null,
        priority: null,
        expiration: null,
        key: 'order-7',
        keyEncoding: 'TEXT',
        headers: [],
        stringProperties: {},
      }),
    );
    renderWithProviders(<MessageDetailPanel {...base} partition={3} messageId="146" />);
    expect(await screen.findByRole('dialog', { name: 'Partition 3 · offset 146' })).toBeInTheDocument();
    const record = await screen.findByRole('group', { name: 'Record' });
    expect(within(record).getByText('Partition')).toBeInTheDocument();
    expect(within(record).getByText('order-7')).toBeInTheDocument();
    expect(screen.queryByText('Priority')).not.toBeInTheDocument();
    expect(screen.queryByText('Durability')).not.toBeInTheDocument();
  });

  it('says a tombstone has nothing to decode, and a plain record does not borrow that sentence', async () => {
    mockDetail(detail({ node: null, tombstone: true, body: null, decoded: { reason: 'no-schema-id' } }));
    const { unmount } = renderWithProviders(<MessageDetailPanel {...base} messageId="146" />);
    expect(await screen.findByText('A tombstone has no value, so there is nothing to decode.')).toBeInTheDocument();
    unmount();
    mockDetail(detail({ node: null, tombstone: false, decoded: { reason: 'no-schema-id' } }));
    renderWithProviders(<MessageDetailPanel {...base} messageId="147" />);
    expect(await screen.findByText(/does not start with a schema id/)).toBeInTheDocument();
    expect(screen.queryByText(/tombstone/i)).not.toBeInTheDocument();
  });

  it('shows no record headers section for a message that has none', async () => {
    mockDetail(detail({ headers: [] }));
    renderWithProviders(<MessageDetailPanel {...base} messageId="146" />);
    await screen.findByRole('heading', { level: 3, name: 'Headers' });
    expect(screen.queryByRole('group', { name: 'Record headers' })).not.toBeInTheDocument();
  });

  it('holds the drawer open at its final size with a labelled status while the message loads', async () => {
    server.use(
      http.get('*/api/v1/clusters/:c/resources/artemis.queue/:q/messages/:id', async () => {
        await new Promise(() => {});
      }),
    );
    renderWithProviders(<MessageDetailPanel {...base} messageId="146" />);

    const dialog = await screen.findByRole('dialog', { name: 'Message 146' });
    expect(await within(dialog).findByRole('status')).toHaveTextContent('Loading the message');
  });

  it('states why the message could not be read, with a retry that reads it again', async () => {
    // The read fails until Retry is pressed, however often it is attempted before that, so the
    // test does not depend on how many reads the panel makes while it mounts.
    let retried = false;
    server.use(
      http.get('*/api/v1/clusters/:c/resources/artemis.queue/:q/messages/:id', () =>
        retried
          ? HttpResponse.json(detail())
          : HttpResponse.json({ title: 'Cluster unreachable', detail: 'No node answered.' }, { status: 502 }),
      ),
    );
    const user = userEvent.setup();
    renderWithProviders(<MessageDetailPanel {...base} messageId="146" />);

    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('Rahdar failed to complete the request');
    retried = true;
    await user.click(within(alert).getByRole('button', { name: 'Retry' }));

    expect(await screen.findByRole('heading', { level: 3, name: 'Headers' })).toBeInTheDocument();
  });
});
