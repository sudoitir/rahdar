import { branding } from '../../branding.ts';
import { elapsedLabel } from '../time/time.ts';

/** What one look at the releases found, newest first. */
export type ReleaseCheck = { checkedAt: number; releases: Release[] };

/** The one place the browser asks, by the host it names in words. */
export const SITE_HOST = new URL(branding.releaseFeedUrl).host;

/** A stable release, as the update check reads it from the project site's list. */
export type Release = { version: string; publishedAt: string; url: string; breaking: boolean };

const CALVER = /^(\d{4})\.(\d{2})\.(\d+)$/;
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

/** The releases of the site's list (`{ schema: 1, releases }`), CalVer ones only. */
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

const isAbort = (error: unknown) => error instanceof DOMException && error.name === 'AbortError';

/** How long ago, in the console's short form; under a minute it is "just now". */
export function agoWords(ms: number): string {
  return ms < 60_000 ? 'just now' : `${elapsedLabel(ms)} ago`;
}

/** The upgrade guide for this upgrade: it names the running and the target version in its steps. */
export function upgradeGuideHref(running: string | null, target: string | null): string {
  const params = new URLSearchParams();
  if (running) params.set('from', running);
  if (target) params.set('to', target);
  const query = params.toString();
  return query ? `${branding.upgradeGuideUrl}?${query}` : branding.upgradeGuideUrl;
}

const newestFirst = (releases: Release[]) => [...releases].sort((a, b) => compareCalVer(b.version, a.version));

/**
 * The stable releases, newest first, from the project site's list. A refusal, a network failure or an answer that
 * is not a release list is an Error that names the cause in words. An abort is thrown as it is.
 */
export async function fetchReleases(signal?: AbortSignal): Promise<Pick<ReleaseCheck, 'releases'>> {
  let response: Response;
  try {
    response = await fetch(branding.releaseFeedUrl, { signal, credentials: 'omit' });
  } catch (error) {
    if (isAbort(error)) throw error;
    throw new Error(`${SITE_HOST} could not be reached from this browser`, { cause: error });
  }
  if (!response.ok) throw new Error(`${SITE_HOST} answered ${response.status}`);
  try {
    return { releases: newestFirst(fromSite(await response.json())) };
  } catch (error) {
    if (isAbort(error)) throw error;
    throw new Error(`${SITE_HOST} sent an answer that is not a release list`, { cause: error });
  }
}

/** The sentence about breaking releases among the newer ones, oldest first; empty when none is breaking. */
export function breakingSentence(newer: Release[]): string {
  const versions = newer
    .filter((release) => release.breaking)
    .map((release) => release.version)
    .reverse();
  if (versions.length === 0) return '';
  const list = new Intl.ListFormat('en', { style: 'long', type: 'conjunction' }).format(versions);
  return versions.length === 1
    ? `${list} has breaking changes. Read its notes before upgrading.`
    : `${list} have breaking changes. Read their notes before upgrading.`;
}
