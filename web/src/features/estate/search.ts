import { METRIC_RANGES, type MetricRange } from '../../kernel/time/ranges.ts';

/** The estate Subscriptions page's navigable state: a name filter, a cluster, sort and page live in the URL. */
export interface EstateSearch {
  q?: string;
  cluster?: string;
  sort?: string;
  page?: number;
}

export function validateEstateSearch(raw: Record<string, unknown>): EstateSearch {
  const out: EstateSearch = {};
  if (typeof raw.q === 'string' && raw.q) out.q = raw.q;
  if (typeof raw.cluster === 'string' && raw.cluster) out.cluster = raw.cluster;
  if (typeof raw.sort === 'string' && raw.sort) out.sort = raw.sort;
  const page = Number(raw.page);
  if (Number.isFinite(page) && page > 1) out.page = Math.floor(page);
  return out;
}

/** The Dashboard's navigable state (non-negotiable #9): what is viewed lives in the URL, so a view can be shared. */
export interface DashboardSearch {
  /** The window of the history charts; `1h` when the URL names none. */
  range: MetricRange;
  /** `cluster`: the charts' largest contributors. */
  split?: 'cluster';
  /** How the clusters are shown; cards when the URL names none. */
  view: 'cards' | 'table';
  /** A system id and an environment id that narrow the clusters panel only. */
  system?: string;
  env?: string;
  health?: 'attention' | 'healthy';
  /** Forces the healthy clusters open or folded, over the default of folding above 96. */
  healthy?: 'show' | 'hide';
}

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const SYSTEM_ID = /^[a-z][a-z0-9-]*$/;

/** Reads the Dashboard's search strictly: a value it does not know is ignored, never an error. */
export function parseDashboardSearch(raw: Record<string, unknown>): DashboardSearch {
  const range = METRIC_RANGES.find((r) => r === raw.range) ?? '1h';
  const out: DashboardSearch = { range, view: raw.view === 'table' ? 'table' : 'cards' };
  if (raw.split === 'cluster') out.split = 'cluster';
  if (typeof raw.system === 'string' && SYSTEM_ID.test(raw.system)) out.system = raw.system;
  if (typeof raw.env === 'string' && UUID.test(raw.env)) out.env = raw.env;
  if (raw.health === 'attention' || raw.health === 'healthy') out.health = raw.health;
  if (raw.healthy === 'show' || raw.healthy === 'hide') out.healthy = raw.healthy;
  return out;
}
