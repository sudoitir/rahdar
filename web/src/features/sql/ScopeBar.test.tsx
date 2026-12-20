import { useState } from 'react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';

import { renderWithProviders } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';

import type { SearchPlan } from './api.ts';
import { planOf, LEGACY, PROD_EU, PROD_US, STG } from './planFixture.ts';
import { clustersLabel, SEARCH_TZ_KEY, timeLabel } from './scopeLabels.ts';
import { ScopeBar } from './ScopeBar.tsx';

const ALL = [PROD_EU, PROD_US, STG, LEGACY];

function Harness({
  plan,
  query = 'SELECT * FROM orders',
  onChange,
}: {
  plan?: SearchPlan;
  query?: string;
  onChange: (q: string) => void;
}) {
  const [text, setText] = useState(query);
  return (
    <ScopeBar
      plan={plan}
      query={text}
      clusters={ALL}
      onQueryChange={(q) => {
        setText(q);
        onChange(q);
      }}
      onShowInQuery={vi.fn()}
    />
  );
}

beforeEach(() => {
  localStorage.clear();
  server.use(
    http.get('/api/v1/sql/catalogue', () =>
      HttpResponse.json({ columns: [], functions: [], keywords: [], wildcards: [], examples: [] }),
    ),
  );
});

describe('the scope bar labels', () => {
  it('says what will be searched in each state', () => {
    expect(clustersLabel(planOf())).toBe('All 2 clusters');
    const one = planOf({ scope: { ...planOf().scope, kind: 'LIST', searched: [PROD_EU] } });
    expect(clustersLabel(one)).toBe('prod-eu');
    expect(clustersLabel(planOf({ scope: { ...planOf().scope, searched: [PROD_EU] } }))).toBe('All clusters');
    const three = planOf({ scope: { ...planOf().scope, kind: 'LIST', searched: [PROD_EU, PROD_US, STG] } });
    expect(clustersLabel(three)).toBe('prod-eu, prod-us +1');
    expect(clustersLabel(planOf({ scope: { ...planOf().scope, kind: 'CUSTOM' } }))).toBe('Custom (set in query)');
    expect(timeLabel(planOf(), 'utc')).toBe('Any time');
    const rel = planOf({ time: { kind: 'RELATIVE', clause: null, from: null, to: null, relative: '1 hour' } });
    expect(timeLabel(rel, 'utc')).toBe('Last 1 hour');
    const abs = planOf({
      time: {
        kind: 'ABSOLUTE',
        clause: null,
        from: '2026-12-19T10:00:00Z',
        to: '2026-12-19T11:30:00Z',
        relative: null,
      },
    });
    expect(timeLabel(abs, 'utc')).toBe('19 Dec 10:00 – 11:30 UTC');
  });
});

describe('ScopeBar', () => {
  it('holds the place of both triggers until the plan answers', () => {
    renderWithProviders(<Harness onChange={vi.fn()} />);
    expect(screen.getAllByText('Reading your clusters').length).toBe(2);
  });

  it('writes the chosen clusters into the query', async () => {
    const onChange = vi.fn();
    renderWithProviders(<Harness plan={planOf()} onChange={onChange} />);
    await userEvent.click(screen.getByRole('button', { name: /Clusters: All 2 clusters/ }));
    await userEvent.click(await screen.findByRole('checkbox', { name: 'prod-eu' }));
    expect(onChange).toHaveBeenLastCalledWith("SELECT * FROM orders WHERE cluster = 'prod-eu'");
  });

  it('shows a cluster without message:read disabled, with its reason', async () => {
    const plan = planOf({ scope: { ...planOf().scope, searched: [PROD_EU], notReadable: [PROD_US] } });
    renderWithProviders(<Harness plan={plan} onChange={vi.fn()} />);
    await userEvent.click(screen.getByRole('button', { name: /Clusters:/ }));
    expect(await screen.findByRole('checkbox', { name: 'prod-us' })).toBeDisabled();
    expect(screen.getByText('Needs message:read on prod-us')).toBeInTheDocument();
  });

  it('links each left-out cluster to why', async () => {
    const plan = planOf({ scope: { ...planOf().scope, searched: [PROD_EU, PROD_US, STG], leftOut: 1 } });
    renderWithProviders(<Harness plan={plan} onChange={vi.fn()} />);
    await userEvent.click(screen.getByRole('button', { name: /Clusters:/ }));
    expect(await screen.findByText(/1 left out/)).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Why qa-legacy' })).toBeInTheDocument();
  });

  it('shows only a notice for a CUSTOM scope', async () => {
    const plan = planOf({ scope: { ...planOf().scope, kind: 'CUSTOM' } });
    renderWithProviders(<Harness plan={plan} onChange={vi.fn()} />);
    await userEvent.click(screen.getByRole('button', { name: /Clusters: Custom/ }));
    expect(await screen.findByText(/sets its clusters in a way this list cannot edit/)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Show in query' })).toBeInTheDocument();
    expect(screen.queryByRole('checkbox')).toBeNull();
  });

  it('writes a relative preset as the time clause', async () => {
    const onChange = vi.fn();
    renderWithProviders(<Harness plan={planOf()} onChange={onChange} />);
    await userEvent.click(screen.getByRole('button', { name: /Time: Any time/ }));
    await userEvent.click(await screen.findByRole('button', { name: 'Last 1 hour' }));
    expect(onChange).toHaveBeenLastCalledWith("SELECT * FROM orders WHERE timestamp >= now() - INTERVAL '1 hour'");
  });

  it('stores the time zone the viewer picks', async () => {
    renderWithProviders(<Harness plan={planOf()} onChange={vi.fn()} />);
    await userEvent.click(screen.getByRole('button', { name: /Time:/ }));
    const group = await screen.findByRole('radiogroup', { name: 'Time zone' });
    await userEvent.click(within(group).getByText(/^Local/));
    expect(localStorage.getItem(SEARCH_TZ_KEY)).toBe('"local"');
  });
});
