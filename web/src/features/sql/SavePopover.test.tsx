import { describe, expect, it, vi } from 'vitest';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { Button } from '@mantine/core';

import { renderWithProviders } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';

import type { SavedSearch } from './api.ts';
import { SavePopover } from './SavePopover.tsx';

const loaded: SavedSearch = {
  id: 's1',
  name: 'Failed orders',
  query: 'SELECT * FROM orders',
  visibility: 'SHARED',
  owner: { id: 'u1', name: 'Ana' },
  mine: true,
  updatedAt: '2026-12-18T10:00:00Z',
  hiddenClusters: 0,
};

function open(over: { loaded?: SavedSearch | null } = {}) {
  const onOpenChange = vi.fn();
  const onSaved = vi.fn();
  renderWithProviders(
    <SavePopover
      query="SELECT * FROM orders WHERE priority > 4"
      loaded={over.loaded ?? null}
      opened
      onOpenChange={onOpenChange}
      onSaved={onSaved}
    >
      <Button>Save</Button>
    </SavePopover>,
  );
  return { onOpenChange, onSaved };
}

function record(method: 'post' | 'put', path: string, answer: SavedSearch | Response) {
  const bodies: unknown[] = [];
  server.use(
    http[method](path, async ({ request }) => {
      bodies.push(await request.json());
      return answer instanceof Response ? answer : HttpResponse.json(answer, { status: method === 'post' ? 201 : 200 });
    }),
  );
  return bodies;
}

/** The submit button; the Save button that anchors the popover has the same name. */
function submitButton() {
  return within(screen.getByRole('textbox', { name: /Name/ }).closest('form')!).getByRole('button', { name: 'Save' });
}

describe('SavePopover', () => {
  it('asks for a name and who can see the query, private by default', async () => {
    open();
    expect(await screen.findByLabelText('Save this query')).toBeInTheDocument();
    expect(screen.getByRole('textbox', { name: /Name/ })).toBeInTheDocument();
    expect(screen.getByRole('radio', { name: 'Only me' })).toBeChecked();
    expect(screen.queryByRole('button', { name: 'Save as new' })).not.toBeInTheDocument();
    expect(screen.queryByText(/sees the query text/)).not.toBeInTheDocument();
  });

  it('refuses an empty name on submit with the reason beside the field and saves nothing', async () => {
    let posted = 0;
    server.use(
      http.post('/api/v1/sql/saved', () => {
        posted += 1;
        return HttpResponse.json(loaded, { status: 201 });
      }),
    );
    open();
    await screen.findByRole('textbox', { name: /Name/ });
    await userEvent.click(submitButton());

    expect(await screen.findByText('Enter a name for this query.')).toBeInTheDocument();
    expect(posted).toBe(0);
  });

  it('refuses a name longer than the limit', async () => {
    open();
    const name = await screen.findByRole('textbox', { name: /Name/ });
    await userEvent.type(name, 'x', { initialSelectionStart: 0 });
    name.removeAttribute('maxlength');
    await userEvent.clear(name);
    await userEvent.paste('x'.repeat(121));
    await userEvent.tab();

    expect(await screen.findByText('Use 120 characters or fewer.')).toBeInTheDocument();
  });

  it('warns what sharing shows when "Everyone" is chosen', async () => {
    open();
    await userEvent.click(await screen.findByRole('radio', { name: 'Everyone' }));

    expect(screen.getByText(/Everyone who can open Message search sees the query text/)).toBeInTheDocument();
  });

  it('saves a new query with the trimmed name, the text in the editor and the chosen visibility, then closes', async () => {
    const bodies = record('post', '/api/v1/sql/saved', { ...loaded, id: 's9', name: 'Priority' });
    const { onOpenChange, onSaved } = open();

    await userEvent.type(await screen.findByRole('textbox', { name: /Name/ }), '  Priority ');
    await userEvent.click(screen.getByRole('radio', { name: 'Everyone' }));
    await userEvent.click(submitButton());

    await vi.waitFor(() => expect(onSaved).toHaveBeenCalledWith(expect.objectContaining({ id: 's9' })));
    expect(bodies).toEqual([
      { name: 'Priority', query: 'SELECT * FROM orders WHERE priority > 4', visibility: 'SHARED' },
    ]);
    expect(onOpenChange).toHaveBeenCalledWith(false);
  });

  it('offers to save changes or save as new for a loaded query, and "Save changes" updates it in place', async () => {
    const bodies = record('put', '/api/v1/sql/saved/s1', loaded);
    const { onSaved } = open({ loaded });

    expect(await screen.findByRole('textbox', { name: /Name/ })).toHaveValue('Failed orders');
    expect(screen.getByRole('radio', { name: 'Everyone' })).toBeChecked();
    expect(screen.getByRole('button', { name: 'Save as new' })).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Save changes' }));

    await vi.waitFor(() => expect(onSaved).toHaveBeenCalled());
    expect(bodies).toEqual([
      { name: 'Failed orders', query: 'SELECT * FROM orders WHERE priority > 4', visibility: 'SHARED' },
    ]);
  });

  it('"Save as new" creates another query instead of replacing the loaded one', async () => {
    const bodies = record('post', '/api/v1/sql/saved', { ...loaded, id: 's2', name: 'Failed orders copy' });
    const { onSaved } = open({ loaded });

    const name = await screen.findByRole('textbox', { name: /Name/ });
    await userEvent.clear(name);
    await userEvent.type(name, 'Failed orders copy');
    await userEvent.click(screen.getByRole('button', { name: 'Save as new' }));

    await vi.waitFor(() => expect(onSaved).toHaveBeenCalledWith(expect.objectContaining({ id: 's2' })));
    expect(bodies).toHaveLength(1);
    expect(bodies[0]).toMatchObject({ name: 'Failed orders copy' });
  });

  it('puts a name that is already taken on the name field and keeps the popover open', async () => {
    server.use(
      http.post('/api/v1/sql/saved', () =>
        HttpResponse.json(
          { type: 'about:blank', title: 'Conflict', status: 409, detail: 'exists' },
          { status: 409, headers: { 'Content-Type': 'application/problem+json' } },
        ),
      ),
    );
    const { onOpenChange, onSaved } = open();

    await userEvent.type(await screen.findByRole('textbox', { name: /Name/ }), 'Failed orders');
    await userEvent.click(submitButton());

    expect(await screen.findByText('You already have a query called "Failed orders".')).toBeInTheDocument();
    expect(onSaved).not.toHaveBeenCalled();
    expect(onOpenChange).not.toHaveBeenCalledWith(false);
  });

  it('keeps the popover open and the text when saving fails for another reason', async () => {
    server.use(
      http.post('/api/v1/sql/saved', () =>
        HttpResponse.json(
          { type: 'about:blank', title: 'Server error', status: 500, detail: 'The database is unavailable.' },
          { status: 500, headers: { 'Content-Type': 'application/problem+json' } },
        ),
      ),
    );
    const { onSaved, onOpenChange } = open();

    const name = await screen.findByRole('textbox', { name: /Name/ });
    await userEvent.type(name, 'Priority');
    await userEvent.click(submitButton());

    await vi.waitFor(() => expect(screen.getAllByRole('button', { name: 'Save' }).at(-1)).toBeEnabled());
    expect(onSaved).not.toHaveBeenCalled();
    expect(onOpenChange).not.toHaveBeenCalledWith(false);
    expect(name).toHaveValue('Priority');
  });

  it('closes without saving on Cancel', async () => {
    const { onOpenChange, onSaved } = open();
    await userEvent.click(await screen.findByRole('button', { name: 'Cancel' }));

    expect(onOpenChange).toHaveBeenCalledWith(false);
    expect(onSaved).not.toHaveBeenCalled();
  });
});
