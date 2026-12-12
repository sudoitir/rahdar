import { computed, onMounted, ref } from 'vue';
import built from './releases.generated.json';

/** One stable release, as `scripts/prepare-docs.ts` writes it and as the console reads it. */
export type Release = { version: string; publishedAt: string; url: string; breaking: boolean };

const CALVER = /^(\d{4})\.(\d{1,2})\.(\d+)$/;
const GITHUB = 'https://api.github.com/repos/sudoitir/rahdar/releases?per_page=30';

const parse = (v: string | null | undefined): number[] | null => {
  const m = CALVER.exec(v ?? '');
  return m ? [Number(m[1]), Number(m[2]), Number(m[3])] : null;
};
export const compare = (a: string, b: string): number => {
  const x = parse(a) ?? [0, 0, 0];
  const y = parse(b) ?? [0, 0, 0];
  return x[0] - y[0] || x[1] - y[1] || x[2] - y[2];
};
const BREAKING = /^#{1,6}\s*breaking\b/im;

type GitHubRelease = { tag_name: string; html_url: string; published_at: string | null; body: string | null; draft: boolean; prerelease: boolean };

const fromGitHub = (list: GitHubRelease[]): Release[] =>
  list
    .filter((r) => !r.draft && !r.prerelease && parse(r.tag_name))
    .map((r) => ({ version: r.tag_name, publishedAt: r.published_at ?? '', url: r.html_url, breaking: BREAKING.test(r.body ?? '') }));

const sorted = (list: Release[]): Release[] => [...list].sort((a, b) => compare(b.version, a.version));

// One list for every component on the page: the build's copy first, so the server-rendered page already names a
// real version, then GitHub's live answer, or this site's own copy when GitHub refuses.
const releases = ref<Release[]>(sorted((built as { releases: Release[] }).releases ?? []));
const from = ref<string | null>(null);
const to = ref<string | null>(null);
let started = false;

async function refresh() {
  try {
    const res = await fetch(GITHUB, { credentials: 'omit', headers: { Accept: 'application/vnd.github+json' } });
    if (!res.ok) throw new Error(String(res.status));
    const live = fromGitHub((await res.json()) as GitHubRelease[]);
    if (live.length) return void (releases.value = sorted(live));
  } catch {
    // GitHub refused or could not be reached: this site's own list is next.
  }
  try {
    const res = await fetch('/releases.json', { credentials: 'omit' });
    if (res.ok) {
      const list = ((await res.json()) as { releases?: Release[] }).releases ?? [];
      if (list.length) releases.value = sorted(list);
    }
  } catch {
    // Keep the build's copy.
  }
}

/** The upgrade this page describes: `?from=` and `?to=` when the console sent them, else the newest release. */
export function useUpgradeTarget() {
  onMounted(() => {
    const params = new URLSearchParams(window.location.search);
    from.value = parse(params.get('from')) ? params.get('from') : null;
    to.value = parse(params.get('to')) ? params.get('to') : null;
    if (!started) {
      started = true;
      void refresh();
    }
  });
  const latest = computed(() => releases.value[0]?.version ?? null);
  const target = computed(() => to.value ?? latest.value);
  const skipped = computed(() =>
    from.value && target.value
      ? releases.value.filter((r) => compare(r.version, from.value!) > 0 && compare(r.version, target.value!) <= 0)
      : [],
  );
  return { from, target, skipped, latest };
}
