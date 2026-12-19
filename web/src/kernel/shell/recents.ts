/**
 * The views and resources an operator opened most recently on a cluster, or on the estate's own pages, for the
 * palette's Recent group (ADR-0109, ADR-0270). A scope is a cluster's id or `'estate'`, and the two never mix.
 * Browser-local and per viewer: a convenience that is fine to lose with site data, never state anything depends on.
 */
export interface Recent {
  label: string;
  /** Where it is: the pathname, and the search it was opened with. */
  to: string;
  search: Record<string, unknown>;
  /** What kind of place it is, shown as the entry's description. */
  kind: string;
}

const MAX = 8;
const key = (scope: string) => `as:recents:${scope}`;

export function readRecents(scope: string): Recent[] {
  try {
    const raw = globalThis.localStorage.getItem(key(scope));
    const parsed: unknown = raw ? JSON.parse(raw) : [];
    return Array.isArray(parsed)
      ? parsed.filter((r): r is Recent => typeof r?.label === 'string' && typeof r?.to === 'string').slice(0, MAX)
      : [];
  } catch {
    return [];
  }
}

/** Records a visit, most recent first, one entry per label. */
export function recordRecent(scope: string, recent: Recent) {
  try {
    const next = [recent, ...readRecents(scope).filter((r) => r.label !== recent.label)].slice(0, MAX);
    globalThis.localStorage.setItem(key(scope), JSON.stringify(next));
  } catch {
    // Storage refused (private window, quota): recents are a convenience, and silently absent.
  }
}
