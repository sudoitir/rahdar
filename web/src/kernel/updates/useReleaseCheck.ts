import { useState } from 'react';
import { useQuery, type QueryObserverResult } from '@tanstack/react-query';

import { request } from '../api/request.ts';
import type { components } from '../api/schema.d.ts';
import { useCan } from '../auth/useCan.ts';
import { useManifest } from '../manifest.ts';
import { compareCalVer, fetchReleases, parseCalVer, type Release, type ReleaseCheck } from './releases.ts';

/** The setting that turns the look off for the whole installation (`UpdateCheckSettings`). */
export const CHECK_SETTING_KEY = 'updates.check-for-releases';

const STORED_CHECK = 'rahdar.update-check';
const STORED_SKIP = 'rahdar.update-skipped';
const DAY_MS = 24 * 60 * 60 * 1_000;

type Settings = components['schemas']['SettingsResponse'];

function readJson(key: string): unknown {
  try {
    return JSON.parse(localStorage.getItem(key) ?? 'null');
  } catch {
    return null;
  }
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
  if (
    typeof value?.checkedAt !== 'number' ||
    (value.source !== 'github' && value.source !== 'site') ||
    !Array.isArray(value.releases) ||
    !value.releases.every(isRelease)
  ) {
    return undefined;
  }
  return { checkedAt: value.checkedAt, source: value.source, releases: value.releases };
}

function store(key: string, value: string) {
  try {
    localStorage.setItem(key, value);
  } catch {
    // Storage may be full or refused; the look still works, it is only asked again on the next load.
  }
}

/** Why nothing is looked up, for the Updates tab to say; the header chip just stays away. */
export type CheckOff = 'build' | 'permission' | 'setting';

/**
 * Whether a newer stable release is out, for an administrator, asked of GitHub (or the site's own list) by
 * this browser at most once a day. The server never contacts either. Nothing is asked for a nightly, snapshot
 * or local build, for someone without `settings:write`, while grants or the setting are still loading, or when
 * the installation turned the look off.
 */
export function useReleaseCheck() {
  const manifest = useManifest().data;
  const { can, loading } = useCan();
  const running = manifest?.productVersion && parseCalVer(manifest.productVersion) ? manifest.productVersion : null;
  const admin = !loading && can('settings:write');
  const [stored] = useState(readStoredCheck);
  const [skippedVersion, setSkippedVersion] = useState(() => localStorage.getItem(STORED_SKIP));

  // The same key and shape as the Settings page, so the two share one answer.
  const settings = useQuery({
    queryKey: ['settings'],
    queryFn: () => request<Settings>('/settings'),
    enabled: running !== null && admin,
  });
  const setting = settings.data?.settings[CHECK_SETTING_KEY];
  const settingOn = settings.data ? setting?.value !== 'false' : undefined;
  const enabled = running !== null && admin && settingOn === true;

  const query = useQuery({
    queryKey: ['updates', 'releases'],
    queryFn: async ({ signal }): Promise<ReleaseCheck> => {
      const check = { checkedAt: Date.now(), ...(await fetchReleases(signal)) };
      store(STORED_CHECK, JSON.stringify(check));
      return check;
    },
    enabled,
    staleTime: DAY_MS,
    retry: false,
    refetchOnWindowFocus: false,
    initialData: stored,
    initialDataUpdatedAt: stored?.checkedAt,
  });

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
    source: query.data?.source ?? null,
    checkedAt: query.data?.checkedAt ?? null,
    error: query.error,
    isFetching: query.isFetching,
    /** Looks again now, whatever the age of the last look. */
    checkNow: (): Promise<QueryObserverResult<ReleaseCheck, Error>> => query.refetch(),
    /** The Settings tab that holds the switch, from the server's own category for it. */
    settingsTab: setting?.category ?? 'settings',
    skipped: latest !== null && latest.version === skippedVersion,
    /** Stops offering the newest release; a later one is offered again. */
    skip: () => {
      if (!latest) return;
      store(STORED_SKIP, latest.version);
      setSkippedVersion(latest.version);
    },
  };
}
