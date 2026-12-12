import { describe, expect, it } from 'vitest';
import { http, HttpResponse } from 'msw';

import { server } from '../../test/setup.ts';
import { compareCalVer, fetchReleases, fromGitHub, fromSite, parseCalVer } from './releases.ts';

const GITHUB = 'https://api.github.com/repos/sudoitir/rahdar/releases';
const SITE = 'https://rahdar.dev/releases.json';

const release = (tag: string, over: Record<string, unknown> = {}) => ({
  tag_name: tag,
  html_url: `https://github.com/sudoitir/rahdar/releases/tag/${tag}`,
  published_at: '2026-12-01T10:00:00Z',
  draft: false,
  prerelease: false,
  body: '### Added\n- a thing',
  ...over,
});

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

describe('fromGitHub', () => {
  it('drops drafts, prereleases and tags that are not CalVer', () => {
    const releases = fromGitHub([
      release('2026.12.3'),
      release('2026.12.4', { draft: true }),
      release('2026.12.5', { prerelease: true }),
      release('nightly'),
      release('2026.12.2'),
    ]);
    expect(releases.map((r) => r.version)).toEqual(['2026.12.3', '2026.12.2']);
    expect(releases[0]).toEqual({
      version: '2026.12.3',
      publishedAt: '2026-12-01T10:00:00Z',
      url: 'https://github.com/sudoitir/rahdar/releases/tag/2026.12.3',
      breaking: false,
    });
  });

  it('marks a release whose notes have a Breaking heading', () => {
    const [plain, breaking, mentioned] = fromGitHub([
      release('2026.12.1'),
      release('2026.12.2', { body: '### Breaking\n- the API changed\n\n### Added\n- more' }),
      release('2026.12.3', { body: 'This is not breaking at all.' }),
    ]);
    expect([plain.breaking, breaking.breaking, mentioned.breaking]).toEqual([false, true, false]);
  });

  it('refuses an answer that is not a list', () => {
    expect(() => fromGitHub({ message: 'Not Found' })).toThrow();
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
  const site = http.get(SITE, () =>
    HttpResponse.json({
      schema: 1,
      releases: [
        { version: '2026.12.9', publishedAt: '2026-12-02T10:00:00Z', url: 'https://x.test/9', breaking: false },
      ],
    }),
  );

  it('reads GitHub first and sorts newest first', async () => {
    server.use(http.get(GITHUB, () => HttpResponse.json([release('2026.12.2'), release('2026.12.10')])));
    const result = await fetchReleases();
    expect(result.source).toBe('github');
    expect(result.releases.map((r) => r.version)).toEqual(['2026.12.10', '2026.12.2']);
  });

  it('falls back to the site when GitHub answers 403', async () => {
    server.use(
      http.get(GITHUB, () => new HttpResponse(null, { status: 403 })),
      site,
    );
    const result = await fetchReleases();
    expect(result.source).toBe('site');
    expect(result.releases.map((r) => r.version)).toEqual(['2026.12.9']);
  });

  it('falls back to the site when GitHub cannot be reached', async () => {
    server.use(
      http.get(GITHUB, () => HttpResponse.error()),
      site,
    );
    expect((await fetchReleases()).source).toBe('site');
  });

  it('falls back to the site when GitHub sends something else', async () => {
    server.use(
      http.get(GITHUB, () => HttpResponse.json({ message: 'nope' })),
      site,
    );
    expect((await fetchReleases()).source).toBe('site');
  });

  it('says what both sources did when both fail', async () => {
    server.use(
      http.get(GITHUB, () => new HttpResponse(null, { status: 403 })),
      http.get(SITE, () => HttpResponse.error()),
    );
    await expect(fetchReleases()).rejects.toThrow('GitHub answered 403 (rate limit); rahdar.dev could not be reached');
  });
});
