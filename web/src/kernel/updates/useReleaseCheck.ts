import { useState, useSyncExternalStore } from 'react';
import { useQuery, useQueryClient, type QueryObserverResult } from '@tanstack/react-query';

import { request } from '../api/request.ts';
import type { components } from '../api/schema.d.ts';
import { useCan } from '../auth/useCan.ts';
import { useManifest } from '../manifest.ts';
import { compareCalVer, fetchReleases, parseCalVer, type Release, type ReleaseCheck } from './releases.ts';

/** The setting that turns the look off for the whole installation (`UpdateCheckSettings`). */
export const CHECK_SETTING_KEY = 'updates.check-for-releases';

const STORED_CHECK = 'rahdar.update-check';
const STORED_FAILURE = 'rahdar.update-check-failure';
const STORED_FAILURE_HIDDEN = 'rahdar.update-check-failure-hidden';
const STORED_SKIP = 'rahdar.update-skipped';
const RELEASES_KEY = ['updates', 'releases'];
const DAY_MS = 24 * 60 * 60 * 1_000;
const HIDE_MS = 7 * DAY_MS;

type Settings = components['schemas']['SettingsResponse'];

/** A look that failed, as it is remembered for a day so a reload does not ask again. */
export type CheckFailure = { failedAt: number; cause: string };

// Storage may be blocked (a SecurityError on access), full or refused: every access is guarded, and the look
// still works, it is only asked again on the next load. What cannot be written is kept for this page load.
const PREFS_CHANGED = 'rahdar:update-prefs';
const unwritten = new Map<string, string | null>();

function readItem(key: string): string | null {
  try {
    return localStorage.getItem(key);
  } catch {
    return unwritten.get(key) ?? null;
  }
}

function readJson(key: string): unknown {
  try {
    return JSON.parse(readItem(key) ?? 'null');
  } catch {
    return null;
  }
}

function write(key: string, value: string | null) {
  try {
    if (value === null) localStorage.removeItem(key);
    else localStorage.setItem(key, value);
    unwritten.delete(key);
  } catch {
    unwritten.set(key, value);
  }
  window.dispatchEvent(new Event(PREFS_CHANGED));
}

const store = (key: string, value: string) => write(key, value);
const forget = (key: string) => write(key, null);

function subscribe(onChange: () => void) {
  window.addEventListener(PREFS_CHANGED, onChange);
  window.addEventListener('storage', onChange);
  return () => {
    window.removeEventListener(PREFS_CHANGED, onChange);
    window.removeEventListener('storage', onChange);
  };
}

const isRelease = (value: unknown): value is Release => {
  const r = value as Partial<Release> | null;
  return (
    typeof r?.version === 'string' &&
    typeof r.publishedAt === 'string' &&
    typeof r.url === 'string' &&
    typeof r.breaking === 'boolean'
  );
};

/** The last look this browser stored, or nothing when there is none or it is not what this code wrote. */
function readStoredCheck(): ReleaseCheck | undefined {
  const value = readJson(STORED_CHECK) as Partial<ReleaseCheck> | null;
  if (typeof value?.checkedAt !== 'number' || !Array.isArray(value.releases) || !value.releases.every(isRelease)) {
    return undefined;
  }
  return { checkedAt: value.checkedAt, releases: value.releases };
}

/** The last failed look, when it is less than a day old. */
function readStoredFailure(): CheckFailure | null {
  const value = readJson(STORED_FAILURE) as Partial<CheckFailure> | null;
  if (typeof value?.failedAt !== 'number' || typeof value.cause !== 'string') return null;
  return Date.now() - value.failedAt < DAY_MS ? { failedAt: value.failedAt, cause: value.cause } : null;
}

/** Why nothing is looked up, for the Updates tab to say; the header chip just stays away. */
export type CheckOff = 'build' | 'permission' | 'setting';

/**
 * Whether a newer stable release is out, for an administrator, asked of the project's site by this browser at
 * most once a day, a failed look included. The server never contacts it. Nothing is asked for a nightly,
 * snapshot or local build, for someone without `settings:write`, while grants or the setting are still loading,
 * or when the installation turned the look off.
 */
export function useReleaseCheck() {
  const manifest = useManifest().data;
  const { can, loading } = useCan();
  const running = manifest?.productVersion && parseCalVer(manifest.productVersion) ? manifest.productVersion : null;
  const admin = !loading && can('settings:write');
  const [stored] = useState(readStoredCheck);
  const [storedFailure] = useState(readStoredFailure);
  // Read from storage each time, so every use of this hook, the header's and the tab's, sees one answer.
  const skippedVersion = useSyncExternalStore(subscribe, () => readItem(STORED_SKIP));
  const hiddenRaw = useSyncExternalStore(subscribe, () => readItem(STORED_FAILURE_HIDDEN));
  const hiddenUntil = Number(hiddenRaw) > Date.now() ? Number(hiddenRaw) : null;

  // The same key and shape as the Settings page, so the two share one answer.
  const settings = useQuery({
    queryKey: ['settings'],
    queryFn: () => request<Settings>('/settings'),
    enabled: running !== null && admin,
  });
  const setting = settings.data?.settings[CHECK_SETTING_KEY];
  const settingOn = settings.data ? setting?.value !== 'false' : undefined;
  const enabled = running !== null && admin && settingOn === true;

  // A look that failed, in this page or a day ago, is not repeated by a mount; "Try again" and "Check now" ask.
  const failedHere = useQueryClient().getQueryState(RELEASES_KEY)?.status === 'error';
  const query = useQuery({
    queryKey: RELEASES_KEY,
    queryFn: async ({ signal }): Promise<ReleaseCheck> => {
      try {
        const check = { checkedAt: Date.now(), ...(await fetchReleases(signal)) };
        store(STORED_CHECK, JSON.stringify(check));
        forget(STORED_FAILURE);
        return check;
      } catch (error) {
        if (!(error instanceof DOMException && error.name === 'AbortError')) {
          const failed = { failedAt: Date.now(), cause: error instanceof Error ? error.message : 'Unknown error' };
          store(STORED_FAILURE, JSON.stringify(failed));
        }
        throw error;
      }
    },
    enabled: enabled && storedFailure === null && !failedHere,
    staleTime: DAY_MS,
    retry: false,
    refetchOnWindowFocus: false,
    initialData: stored,
    initialDataUpdatedAt: stored?.checkedAt,
  });

  const failure: CheckFailure | null = query.error
    ? { failedAt: query.errorUpdatedAt, cause: query.error.message }
    : storedFailure && query.dataUpdatedAt <= storedFailure.failedAt
      ? storedFailure
      : null;
  const releases = query.data?.releases ?? [];
  const latest = releases[0] ?? null;
  const newer = running ? releases.filter((release) => compareCalVer(release.version, running) > 0) : [];
  const disabledBecause: CheckOff | null =
    running === null ? 'build' : loading || admin ? (settingOn === false ? 'setting' : null) : 'permission';

  return {
    enabled,
    disabledBecause,
    running,
    latest,
    newer,
    breakingCount: newer.filter((release) => release.breaking).length,
    /** The last look that worked; kept when a later one fails. */
    checkedAt: query.data?.checkedAt ?? null,
    /** The look that failed, remembered for a day, or nothing once one works. */
    failure,
    isFetching: query.isFetching,
    /** Looks again now, whatever the age of the last look or of a failure. */
    checkNow: (): Promise<QueryObserverResult<ReleaseCheck, Error>> => query.refetch(),
    /** The Settings tab that holds the switch, from the server's own category for it. */
    settingsTab: setting?.category ?? 'settings',
    skipped: latest !== null && latest.version === skippedVersion,
    skippedVersion,
    /** Stops offering the newest release; a later one is offered again. */
    skip: () => {
      if (!latest) return;
      store(STORED_SKIP, latest.version);
    },
    unskip: () => {
      forget(STORED_SKIP);
    },
    /** When the failure notice stays hidden until, or nothing when it shows. */
    failureHiddenUntil: hiddenUntil,
    hideFailure: () => {
      store(STORED_FAILURE_HIDDEN, String(Date.now() + HIDE_MS));
    },
    showFailure: () => {
      forget(STORED_FAILURE_HIDDEN);
    },
  };
}
