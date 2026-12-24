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

/** The Catalog's navigable state: what it is narrowed to, and the open row. */
export interface CatalogSearch extends EstateSearch {
  type?: 'DESTINATION' | 'SUBSCRIPTION';
  tag?: string;
  /** A team's id, or `none` for what no team owns. */
  owner?: string;
  /** The open row: its cluster and its canonical id. */
  open?: string;
}

export function validateCatalogSearch(raw: Record<string, unknown>): CatalogSearch {
  const out: CatalogSearch = validateEstateSearch(raw);
  if (raw.type === 'DESTINATION' || raw.type === 'SUBSCRIPTION') out.type = raw.type;
  if (typeof raw.tag === 'string' && raw.tag) out.tag = raw.tag;
  if (typeof raw.owner === 'string' && raw.owner) out.owner = raw.owner;
  if (typeof raw.open === 'string' && raw.open) out.open = raw.open;
  return out;
}

/** The Dashboard's navigable state (non-negotiable #9): what is viewed lives in the URL, so a view can be shared. */
export interface DashboardSearch {
  /** The window of the history charts; `1h` when the URL names none. */
  range: MetricRange;
}

/** Reads the Dashboard's search strictly: a value it does not know is ignored, never an error. */
export const parseDashboardSearch = (raw: Record<string, unknown>): DashboardSearch => ({
  range: METRIC_RANGES.find((r) => r === raw.range) ?? '1h',
});
