import { useState } from 'react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';

import { renderWithProviders } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';

import { AddFilterPopover } from './AddFilterPopover.tsx';
import { filterPredicate } from './filterPredicate.ts';
import { planOf } from './planFixture.ts';

const COLUMNS = { status: 'string', priority: 'number' };

describe('filterPredicate', () => {
  const base = { field: 'status', operator: 'eq' as const, value: "it's", upper: '' };

  it('quotes a literal and leaves a catalogue column bare', () => {
    expect(filterPredicate(base, COLUMNS)).toBe("status = 'it''s'");
  });

  it('writes a number bare for a numeric column', () => {
    expect(filterPredicate({ ...base, field: 'priority', operator: 'gt', value: '4' }, COLUMNS)).toBe('priority > 4');
  });

  it('writes contains, empty, set and between', () => {
    expect(filterPredicate({ ...base, operator: 'contains', value: 'fail' }, COLUMNS)).toBe("status LIKE '%fail%'");
    expect(filterPredicate({ ...base, operator: 'empty' }, COLUMNS)).toBe('status IS NULL');
    expect(filterPredicate({ ...base, operator: 'set' }, COLUMNS)).toBe('status IS NOT NULL');
    expect(filterPredicate({ ...base, field: 'priority', operator: 'between', value: '1', upper: '5' }, COLUMNS)).toBe(
      'priority BETWEEN 1 AND 5',
    );
  });

  it('keeps a props field as typed and double-quotes an unknown column', () => {
    expect(filterPredicate({ ...base, field: 'props.orderId' }, COLUMNS)).toBe("props.orderId = 'it''s'");
    expect(filterPredicate({ ...base, field: 'order id' }, COLUMNS)).toBe("\"order id\" = 'it''s'");
  });
});

function Harness({ onChange, query }: { onChange: (q: string) => void; query: string }) {
  const [text, setText] = useState(query);
  return (
    <AddFilterPopover
      plan={planOf({
        clauses: {
          select: { from: 0, to: 7 },
          from: { from: 7, to: 20 },
          where: null,
          groupBy: null,
          orderBy: null,
          limit: null,
        },
      })}
      query={text}
      onQueryChange={(q) => {
        setText(q);
        onChange(q);
      }}
    />
  );
}

beforeEach(() => {
  server.use(
    http.get('/api/v1/sql/catalogue', () =>
      HttpResponse.json({
        columns: [{ name: 'status', type: 'string', systems: [], pushdown: 'SCAN', description: '' }],
        functions: [],
        keywords: [],
        wildcards: [],
        examples: [],
      }),
    ),
    http.post('/api/v1/sql/fields', () => HttpResponse.json({ items: [], sampled: 0, clusters: 0 })),
  );
});

describe('AddFilterPopover', () => {
  it('appends the predicate to the query and closes', async () => {
    const onChange = vi.fn();
    renderWithProviders(<Harness onChange={onChange} query="SELECT * FROM orders" />);
    await userEvent.click(screen.getByRole('button', { name: 'Add filter' }));
    await userEvent.type(await screen.findByRole('combobox', { name: /Field/ }), 'status');
    await userEvent.type(screen.getByRole('combobox', { name: /Value/ }), 'FAILED');
    await userEvent.click(screen.getByRole('button', { name: 'Add' }));
    expect(onChange).toHaveBeenLastCalledWith("SELECT * FROM orders WHERE status = 'FAILED'");
  });

  it('names what is missing instead of adding an empty filter', async () => {
    const onChange = vi.fn();
    renderWithProviders(<Harness onChange={onChange} query="SELECT * FROM orders" />);
    await userEvent.click(screen.getByRole('button', { name: 'Add filter' }));
    await userEvent.click(await screen.findByRole('button', { name: 'Add' }));
    expect(await screen.findByText('Choose a field to filter on.')).toBeInTheDocument();
    expect(onChange).not.toHaveBeenCalled();
  });
});
