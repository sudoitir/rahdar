import { describe, expect, it, vi } from 'vitest';
import { cursorPaged } from '../../kernel/api/paging.ts';
import { notify } from '../../ui/notify.ts';
import { http, HttpResponse } from 'msw';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { holdButton } from '../../test/hold.ts';
import { renderAppAt } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';
import { mockKafkaCluster } from '../../test/kafkaCluster.ts';

const ACL = {
  principal: 'User:app',
  host: '*',
  operation: 'read',
  permission: 'allow',
  resourceType: 'topic',
  pattern: 'literal',
  name: 'orders',
};

function serve(list: object, handlers: Parameters<typeof server.use> = []) {
  mockKafkaCluster();
  server.use(
    http.get('*/api/v1/clusters/k1/kafka/acls', () => HttpResponse.json(list)),
    ...handlers,
  );
}

describe('the ACLs when Kafka refuses the account', () => {
  it('says so in place of the table, keeps the controls visible and disabled, and names the grant', async () => {
    mockKafkaCluster();
    server.use(
      http.get('*/api/v1/clusters/k1/kafka/acls', () =>
        HttpResponse.json(
          {
            type: 'https://rahdar.example/problems/kafka-acl-refused',
            title: 'Kafka refused this account',
            status: 403,
            detail: 'The account needs the Describe operation on the Cluster resource.',
          },
          { status: 403, headers: { 'Content-Type': 'application/problem+json' } },
        ),
      ),
    );
    const user = userEvent.setup();
    renderAppAt('/clusters/k1/kafka/acls');

    expect(await screen.findByText('Kafka does not let this account list ACLs')).toBeInTheDocument();
    expect(screen.queryByRole('grid', { name: 'ACLs' })).not.toBeInTheDocument();
    expect(screen.getByRole('textbox', { name: 'Principal' })).toBeDisabled();
    expect(screen.getByRole('button', { name: 'Add an ACL' })).toBeDisabled();
    await user.click(screen.getByRole('button', { name: 'Why adding an ACL is unavailable' }));
    expect(await screen.findByText('Kafka does not let this account list ACLs.')).toBeInTheDocument();
  });
});

describe('the ACLs', () => {
  it('lists them with their permission in words', async () => {
    serve(cursorPaged([ACL, { ...ACL, principal: 'User:bad', permission: 'deny' }]));
    renderAppAt('/clusters/k1/kafka/acls');
    const grid = await screen.findByRole('grid', { name: 'ACLs' });
    expect(await within(grid).findByText('User:app')).toBeInTheDocument();
    expect(within(grid).getByText('Deny')).toBeInTheDocument();
  });

  it('reviews the access a removal would take away, and applies it after a hold with the etag', async () => {
    const calls: { path: string; body: Record<string, unknown> }[] = [];
    serve(cursorPaged([ACL]), [
      http.post('*/api/v1/clusters/k1/kafka/acls\\:preview', async ({ request }) => {
        calls.push({ path: 'preview', body: (await request.json()) as never });
        return HttpResponse.json({
          access: [{ principal: 'User:app', resourceType: 'topic', resource: 'orders', before: ['read'], after: [] }],
          added: 0,
          removed: 1,
          losses: ['User:app loses READ on topic orders'],
          notes: [],
          etag: 'a1',
        });
      }),
      http.post('*/api/v1/clusters/k1/kafka/acls\\:apply', async ({ request }) => {
        calls.push({ path: 'apply', body: (await request.json()) as never });
        return HttpResponse.json({});
      }),
    ]);
    const user = userEvent.setup();
    renderAppAt('/clusters/k1/kafka/acls');
    await user.click(await screen.findByRole('button', { name: /^Remove Allow User:app READ on topic orders/ }));
    expect(screen.getByText('1 change to review')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Review changes' }));

    const dialog = await screen.findByRole('dialog', { name: 'Apply 1 ACL change' });
    expect(within(dialog).getByText('User:app loses READ on topic orders')).toBeInTheDocument();
    await holdButton(within(dialog).getByRole('button', { name: 'Apply 1 change' }));
    await waitFor(() => expect(calls.map((c) => c.path)).toEqual(['preview', 'apply']));
    expect(calls[0].body).toEqual({ add: [], remove: [ACL] });
    expect(calls[1].body).toMatchObject({ etag: 'a1' });
  });

  it('adds an ACL to the changes after checking the principal beside its field', async () => {
    serve(cursorPaged([]));
    const user = userEvent.setup();
    renderAppAt('/clusters/k1/kafka/acls');
    await user.click(await screen.findByRole('button', { name: 'Add an ACL' }));
    const dialog = await screen.findByRole('dialog', { name: 'Add an ACL' });

    await user.type(within(dialog).getByRole('textbox', { name: 'Principal' }), 'app');
    await user.type(within(dialog).getByRole('textbox', { name: 'Resource name' }), 'orders');
    await user.click(within(dialog).getByRole('button', { name: 'Add to the changes' }));
    expect(await within(dialog).findByText(/Write the principal as Type:name/)).toBeInTheDocument();

    await user.clear(within(dialog).getByRole('textbox', { name: 'Principal' }));
    await user.type(within(dialog).getByRole('textbox', { name: 'Principal' }), 'User:app');
    await user.click(within(dialog).getByRole('button', { name: 'Add to the changes' }));
    expect(await screen.findByText('1 ACL to add')).toBeInTheDocument();
    expect(screen.getByText(/Allow User:app READ on topic orders/)).toBeInTheDocument();
  });

  it('holds an add-only change too, and applies it with the etag after the hold', async () => {
    const calls: Record<string, unknown>[] = [];
    serve(cursorPaged([]), [
      http.post('*/api/v1/clusters/k1/kafka/acls\\:preview', () =>
        HttpResponse.json({ access: [], added: 1, removed: 0, losses: [], notes: [], etag: 'e1' }),
      ),
      http.post('*/api/v1/clusters/k1/kafka/acls\\:apply', async ({ request }) => {
        calls.push((await request.json()) as never);
        return HttpResponse.json({});
      }),
    ]);
    const user = userEvent.setup();
    renderAppAt('/clusters/k1/kafka/acls');
    await user.click(await screen.findByRole('button', { name: 'Add an ACL' }));
    const add = await screen.findByRole('dialog', { name: 'Add an ACL' });
    await user.type(within(add).getByRole('textbox', { name: 'Principal' }), 'User:app');
    await user.type(within(add).getByRole('textbox', { name: 'Resource name' }), 'orders');
    await user.click(within(add).getByRole('button', { name: 'Add to the changes' }));
    await user.click(await screen.findByRole('button', { name: 'Review changes' }));

    const dialog = await screen.findByRole('dialog', { name: 'Apply 1 ACL change' });
    const apply = within(dialog).getByRole('button', { name: 'Apply 1 change' });
    await user.click(apply);
    expect(calls).toHaveLength(0);
    await holdButton(apply);
    await waitFor(() => expect(calls).toHaveLength(1));
    expect(calls[0]).toMatchObject({ etag: 'e1' });
  });

  it('asks for the changes to be reviewed again when the ACLs changed since the review', async () => {
    serve(cursorPaged([ACL]), [
      http.post('*/api/v1/clusters/k1/kafka/acls\\:preview', () =>
        HttpResponse.json({ access: [], added: 0, removed: 1, losses: [], notes: [], etag: 'old' }),
      ),
      http.post('*/api/v1/clusters/k1/kafka/acls\\:apply', () =>
        HttpResponse.json({ type: 'about:blank', title: 'Stale', status: 412 }, { status: 412 }),
      ),
    ]);
    const user = userEvent.setup();
    renderAppAt('/clusters/k1/kafka/acls');
    await user.click(await screen.findByRole('button', { name: /^Remove Allow User:app READ/ }));
    await user.click(screen.getByRole('button', { name: 'Review changes' }));
    const dialog = await screen.findByRole('dialog', { name: 'Apply 1 ACL change' });
    await holdButton(within(dialog).getByRole('button', { name: 'Apply 1 change' }));
    expect(await within(dialog).findByRole('button', { name: 'Review again' })).toBeInTheDocument();
  });

  it('gives focus back to Review changes when the review is closed with Escape', async () => {
    serve(cursorPaged([ACL]), [
      http.post('*/api/v1/clusters/k1/kafka/acls\\:preview', () =>
        HttpResponse.json({ access: [], added: 0, removed: 1, losses: [], notes: [], etag: 'a1' }),
      ),
    ]);
    const user = userEvent.setup();
    renderAppAt('/clusters/k1/kafka/acls');
    await user.click(await screen.findByRole('button', { name: /^Remove Allow User:app READ/ }));
    await user.click(screen.getByRole('button', { name: 'Review changes' }));
    await screen.findByRole('dialog', { name: 'Apply 1 ACL change' });
    await user.keyboard('{Escape}');
    await waitFor(() => expect(screen.getByRole('button', { name: 'Review changes' })).toHaveFocus());
  });

  it('marks a rule whose removal is held and offers no second removal', async () => {
    serve(cursorPaged([ACL]), [
      http.post('*/api/v1/clusters/k1/kafka/acls\\:preview', () =>
        HttpResponse.json({ access: [], added: 0, removed: 1, losses: [], notes: [], etag: 'a1' }),
      ),
      http.post('*/api/v1/clusters/k1/kafka/acls\\:apply', () =>
        HttpResponse.json(
          { heldOperation: { summary: 'Change ACLs', expiresAt: '', link: '' } },
          { status: 202, headers: { 'X-Rahdar-Held-Operation': 'h-1' } },
        ),
      ),
    ]);
    const user = userEvent.setup();
    renderAppAt('/clusters/k1/kafka/acls');
    await user.click(await screen.findByRole('button', { name: /^Remove Allow User:app READ/ }));
    await user.click(screen.getByRole('button', { name: 'Review changes' }));
    const dialog = await screen.findByRole('dialog', { name: 'Apply 1 ACL change' });
    await holdButton(within(dialog).getByRole('button', { name: 'Apply 1 change' }));
    expect(await screen.findByText('Held')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /^Remove Allow User:app READ/ })).not.toBeInTheDocument();
    expect(screen.getByText(/User:app \(held\)/)).toBeInTheDocument();
  });

  it('lists what each binding came to when only some were applied', async () => {
    serve(cursorPaged([ACL]), [
      http.post('*/api/v1/clusters/k1/kafka/acls\\:preview', () =>
        HttpResponse.json({ access: [], added: 0, removed: 1, losses: [], notes: [], etag: 'a1' }),
      ),
      http.post('*/api/v1/clusters/k1/kafka/acls\\:apply', () =>
        HttpResponse.json({
          added: 0,
          removed: 0,
          outcome: 'partial',
          bindings: [
            { acl: ACL, action: 'remove', outcome: 'failed', cause: 'Not authorized.' },
            { acl: { ...ACL, name: 'unconfirmed' }, action: 'remove', outcome: 'unknown', cause: 'Nothing answered.' },
          ],
        }),
      ),
    ]);
    const user = userEvent.setup();
    renderAppAt('/clusters/k1/kafka/acls');
    await user.click(await screen.findByRole('button', { name: /^Remove Allow User:app READ/ }));
    await user.click(screen.getByRole('button', { name: 'Review changes' }));
    const dialog = await screen.findByRole('dialog', { name: 'Apply 1 ACL change' });
    await holdButton(within(dialog).getByRole('button', { name: 'Apply 1 change' }));
    expect(await within(dialog).findByText('Applied 0 of 2 ACL changes')).toBeInTheDocument();
    expect(within(dialog).getByText(/Kafka refused: Not authorized\./)).toBeInTheDocument();
    expect(within(dialog).getByText('Failed')).toBeInTheDocument();
    expect(within(dialog).getByText('Not confirmed')).toBeInTheDocument();
    expect(within(dialog).getByText(/did not confirm it, so it may have happened/)).toBeInTheDocument();
  });

  it('tells a refused apply in the dialog, disarms the hold and offers Review again, with no toast over it', async () => {
    const settle = vi.spyOn(notify, 'settle');
    serve(cursorPaged([ACL]), [
      http.post('*/api/v1/clusters/k1/kafka/acls\\:preview', () =>
        HttpResponse.json({ access: [], added: 0, removed: 1, losses: [], notes: [], etag: 'a1' }),
      ),
      http.post('*/api/v1/clusters/k1/kafka/acls\\:apply', () =>
        HttpResponse.json(
          {
            type: 'about:blank',
            title: 'Refused',
            status: 502,
            detail: 'Cluster authorization failed.',
            brokerErrorKind: 'authorization',
          },
          { status: 502 },
        ),
      ),
    ]);
    const user = userEvent.setup();
    renderAppAt('/clusters/k1/kafka/acls');
    await user.click(await screen.findByRole('button', { name: /^Remove Allow User:app READ/ }));
    await user.click(screen.getByRole('button', { name: 'Review changes' }));
    const dialog = await screen.findByRole('dialog', { name: 'Apply 1 ACL change' });
    await holdButton(within(dialog).getByRole('button', { name: 'Apply 1 change' }));
    expect(await within(dialog).findByText('The Kafka cluster did not apply the change')).toBeInTheDocument();
    expect(within(dialog).getByText(/Cluster authorization failed\./)).toBeInTheDocument();
    expect(within(dialog).getByRole('button', { name: 'Review again' })).toBeInTheDocument();
    expect(settle).not.toHaveBeenCalled();
  });
});
