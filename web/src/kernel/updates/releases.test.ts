import { describe, expect, it, vi } from 'vitest';
import { http, HttpResponse } from 'msw';

import { server } from '../../test/setup.ts';
import { breakingSentence, compareCalVer, fetchReleases, fromSite, parseCalVer } from './releases.ts';

const SITE = 'https://rahdar.dev/releases.json';

describe('CalVer', () => {
  it('parses YYYY.MM.N and nothing else', () => {
    expect(parseCalVer('2026.12.4')).toEqual([2026, 12, 4]);
    expect(parseCalVer('2026.09.120')).toEqual([2026, 9, 120]);
    for (const other of ['nightly', 'v2026.12.4', '2026.12', '2026.12.4-rc1', '2026.12.*', '2026.1.4', '']) {
      expect(parseCalVer(other)).toBeNull();
    }
  });

  it('compares by year, month, then patch as numbers', () => {
    expect(compareCalVer('2026.12.4', '2026.12.10')).toBeLessThan(0);
    expect(compareCalVer('2027.01.1', '2026.12.99')).toBeGreaterThan(0);
    expect(compareCalVer('2026.11.3', '2026.12.1')).toBeLessThan(0);
    expect(compareCalVer('2026.12.4', '2026.12.4')).toBe(0);
  });
});

describe('fromSite', () => {
  it('reads schema 1 and keeps CalVer releases', () => {
    const entry = { publishedAt: '2026-12-01T10:00:00Z', url: 'https://example.test/r', breaking: true };
    expect(
      fromSite({
        schema: 1,
        releases: [
          { version: '2026.12.3', ...entry },
          { version: 'nightly', ...entry },
        ],
      }),
    ).toEqual([{ version: '2026.12.3', ...entry }]);
  });

  it('refuses another schema or a release of the wrong shape', () => {
    expect(() => fromSite({ schema: 2, releases: [] })).toThrow();
    expect(() => fromSite({ schema: 1, releases: [{ version: '2026.12.3' }] })).toThrow();
    expect(() => fromSite([])).toThrow();
  });
});

describe('fetchReleases', () => {
  const entry = { version: '2026.12.9', publishedAt: '2026-12-02T10:00:00Z', url: 'https://x.test/9', breaking: false };

  it('reads the site and sorts newest first, without credentials', async () => {
    const spy = vi.spyOn(globalThis, 'fetch');
    server.use(
      http.get(SITE, () => HttpResponse.json({ schema: 1, releases: [{ ...entry, version: '2026.12.2' }, entry] })),
    );
    const result = await fetchReleases();
    expect(result.releases.map((r) => r.version)).toEqual(['2026.12.9', '2026.12.2']);
    expect(spy).toHaveBeenCalledWith(SITE, expect.objectContaining({ credentials: 'omit' }));
    spy.mockRestore();
  });

  it('names the status when the site refuses', async () => {
    server.use(http.get(SITE, () => new HttpResponse(null, { status: 503 })));
    await expect(fetchReleases()).rejects.toThrow('rahdar.dev answered 503');
  });

  it('says so when the site cannot be reached', async () => {
    server.use(http.get(SITE, () => HttpResponse.error()));
    await expect(fetchReleases()).rejects.toThrow('rahdar.dev could not be reached from this browser');
  });

  it('says so when the site sends something else', async () => {
    server.use(http.get(SITE, () => HttpResponse.json({ message: 'nope' })));
    await expect(fetchReleases()).rejects.toThrow('rahdar.dev sent an answer that is not a release list');
  });
});

describe('breakingSentence', () => {
  const r = (version: string, breaking: boolean) => ({ version, publishedAt: '', url: '', breaking });

  it('is empty when nothing is breaking', () => {
    expect(breakingSentence([r('2026.12.6', false)])).toBe('');
  });

  it('names one release', () => {
    expect(breakingSentence([r('2026.12.6', false), r('2026.12.5', true)])).toBe(
      '2026.12.5 has breaking changes. Read its notes before upgrading.',
    );
  });

  it('names several, oldest first', () => {
    expect(breakingSentence([r('2026.12.6', true), r('2026.12.5', true)])).toBe(
      '2026.12.5 and 2026.12.6 have breaking changes. Read their notes before upgrading.',
    );
  });
});
