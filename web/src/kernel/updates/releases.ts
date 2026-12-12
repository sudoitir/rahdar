import { branding } from '../../branding.ts';
import { elapsedLabel } from '../time/time.ts';

/** A stable release, as the update check reads it from GitHub or from the site's own list. */
export type Release = { version: string; publishedAt: string; url: string; breaking: boolean };

export type ReleaseSource = 'github' | 'site';

/** What one look at the releases found, newest first. */
export type ReleaseCheck = { checkedAt: number; source: ReleaseSource; releases: Release[] };

/** The two places the browser asks, by the host it names in words. */
export const SOURCE_HOST: Record<ReleaseSource, string> = {
  github: 'api.github.com',
  site: new URL(branding.releaseFeedUrl).host,
};

/** How the two sources read in a sentence: "via GitHub". */
export const SOURCE_NAME: Record<ReleaseSource, string> = { github: 'GitHub', site: SOURCE_HOST.site };

const CALVER = /^(\d{4})\.(\d{2})\.(\d+)$/;
const BREAKING_HEADING = /^###\s+breaking\b/im;
const FEED_SCHEMA = 1;

/** `YYYY.MM.N` as numbers, or null for anything else (a nightly, a `v` prefix, a suffix). */
export function parseCalVer(value: string): [number, number, number] | null {
  const match = CALVER.exec(value);
  return match ? [Number(match[1]), Number(match[2]), Number(match[3])] : null;
}

/** Negative when `a` is older than `b`; a value that is not CalVer counts as older than any that is. */
export function compareCalVer(a: string, b: string): number {
  const left = parseCalVer(a);
  const right = parseCalVer(b);
  if (!left || !right) return Number(left !== null) - Number(right !== null);
  return left[0] - right[0] || left[1] - right[1] || left[2] - right[2];
}

const isRecord = (value: unknown): value is Record<string, unknown> => typeof value === 'object' && value !== null;

/** The stable releases of a GitHub "list releases" answer: no drafts, no prereleases, CalVer tags only. */
export function fromGitHub(json: unknown): Release[] {
  if (!Array.isArray(json)) throw new TypeError('not a list of releases');
  const releases: Release[] = [];
  for (const item of json) {
    if (!isRecord(item) || item.draft === true || item.prerelease === true) continue;
    const { tag_name: tag, html_url: url, published_at: published, body } = item;
    if (typeof tag !== 'string' || parseCalVer(tag) === null || typeof url !== 'string') continue;
    releases.push({
      version: tag,
      publishedAt: typeof published === 'string' ? published : '',
      url,
      breaking: typeof body === 'string' && BREAKING_HEADING.test(body),
    });
  }
  return releases;
}

/** The releases of the site's own list (`{ schema: 1, releases }`), CalVer ones only. */
export function fromSite(json: unknown): Release[] {
  if (!isRecord(json) || json.schema !== FEED_SCHEMA || !Array.isArray(json.releases)) {
    throw new TypeError('not a release list');
  }
  const releases: Release[] = [];
  for (const item of json.releases) {
    if (!isRecord(item)) throw new TypeError('not a release list');
    const { version, publishedAt, url, breaking } = item;
    if (
      typeof version !== 'string' ||
      typeof publishedAt !== 'string' ||
      typeof url !== 'string' ||
      typeof breaking !== 'boolean'
    ) {
      throw new TypeError('not a release list');
    }
    if (parseCalVer(version) !== null) releases.push({ version, publishedAt, url, breaking });
  }
  return releases;
}

/** GitHub's API address for this project's releases, from the project URL in branding. */
const githubReleasesUrl = () =>
  `https://${SOURCE_HOST.github}/repos${new URL(branding.projectUrl).pathname}/releases?per_page=30`;

const isAbort = (error: unknown) => error instanceof DOMException && error.name === 'AbortError';

/** Reads one source; a refusal, a network failure or a body that is not the expected shape is an Error in words. */
async function readSource(
  source: ReleaseSource,
  url: string,
  init: RequestInit,
  parse: (json: unknown) => Release[],
): Promise<Release[]> {
  const name = SOURCE_NAME[source];
  let response: Response;
  try {
    response = await fetch(url, { ...init, credentials: 'omit' });
  } catch (error) {
    if (isAbort(error)) throw error;
    throw new Error(`${name} could not be reached`, { cause: error });
  }
  if (!response.ok) {
    const limited = response.status === 403 || response.status === 429 ? ' (rate limit)' : '';
    throw new Error(`${name} answered ${response.status}${limited}`);
  }
  try {
    return parse(await response.json());
  } catch (error) {
    if (isAbort(error)) throw error;
    throw new Error(`${name} sent an answer that is not a release list`, { cause: error });
  }
}

/** How long ago, in the console's short form; under a minute it is "just now". */
/** The upgrade guide for this upgrade: it names the running and the target version in its steps. */
export function upgradeGuideHref(running: string | null, target: string | null): string {
  const params = new URLSearchParams();
  if (running) params.set('from', running);
  if (target) params.set('to', target);
  const query = params.toString();
  return query ? `${branding.upgradeGuideUrl}?${query}` : branding.upgradeGuideUrl;
}

export function agoWords(ms: number): string {
  return ms < 60_000 ? 'just now' : `${elapsedLabel(ms)} ago`;
}

const newestFirst = (releases: Release[]) => [...releases].sort((a, b) => compareCalVer(b.version, a.version));

/**
 * The stable releases, newest first: GitHub's list first, then the site's own when GitHub refuses, cannot be
 * reached or answers with something else. Both failing is one Error that names both causes. An abort is not
 * a failure of either, and is thrown as it is.
 */
export async function fetchReleases(signal?: AbortSignal): Promise<Pick<ReleaseCheck, 'source' | 'releases'>> {
  let fromGithubError: unknown;
  try {
    const releases = await readSource(
      'github',
      githubReleasesUrl(),
      { signal, headers: { Accept: 'application/vnd.github+json' } },
      fromGitHub,
    );
    return { source: 'github', releases: newestFirst(releases) };
  } catch (error) {
    if (isAbort(error)) throw error;
    fromGithubError = error;
  }
  try {
    const releases = await readSource('site', branding.releaseFeedUrl, { signal }, fromSite);
    return { source: 'site', releases: newestFirst(releases) };
  } catch (error) {
    if (isAbort(error)) throw error;
    throw new Error(`${(fromGithubError as Error).message}; ${(error as Error).message}`, { cause: error });
  }
}
