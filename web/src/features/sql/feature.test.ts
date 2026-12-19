import { describe, expect, it, vi } from 'vitest';
import { isRedirect } from '@tanstack/react-router';

import { navGroups } from '../../kernel/registry.ts';
import { ledger } from '../../test/features.ts';
import { clusterSearchQuery, sqlFeature } from './feature.ts';
import { parseSearchFragment } from './searchFragment.ts';

describe('the Message search feature', () => {
  it('is an estate page with the letter w, and no longer a cluster view', () => {
    expect(sqlFeature.estateNav?.map((n) => [n.label, n.path, n.hotkey])).toEqual([['Message search', 'search', 'w']]);
    expect(navGroups([sqlFeature], ledger({})).flatMap((g) => g.items)).toEqual([]);
  });

  it('contributes the message index to Artemis clusters only', () => {
    const index = sqlFeature.slots?.['settings.sections']?.find((s) => s.id === 'sql-index');
    expect(index?.feature).toBe('sql.index');
  });

  it('redirects the old cluster address with the cluster written by name, and does not run it', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue(
        new Response(JSON.stringify({ id: 'c1', name: "o'brien" }), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        }),
      ),
    );
    const route = sqlFeature.routes?.cluster?.[0];
    const thrown = await (route?.options.beforeLoad as (o: unknown) => Promise<unknown>)({
      params: { clusterId: 'c1' },
    }).catch((e: unknown) => e);
    vi.unstubAllGlobals();
    expect(isRedirect(thrown)).toBe(true);
    const target = (thrown as { options: { to: string; hash: string; replace: boolean } }).options;
    expect(target).toMatchObject({ to: '/search', replace: true });
    expect(parseSearchFragment(target.hash).live).toBe(false);
    expect(parseSearchFragment(target.hash).q).toBe('SELECT * FROM "*" WHERE cluster = \'o\'\'brien\'');
    const query = clusterSearchQuery("o'brien");
    expect(query).toBe('SELECT * FROM "*" WHERE cluster = \'o\'\'brien\'');
    // The fragment carries the text and no live flag: opening it only fills the editor.
    expect(parseSearchFragment(`q=${encodeURIComponent(query)}`)).toEqual({ q: query, live: false });
  });
});
