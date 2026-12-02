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
