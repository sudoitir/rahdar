/** What the address holds about this page: the cluster it is narrowed to, and the page. */
export interface EstateAlertsSearch {
  cluster?: string;
  page?: number;
}

export function estateAlertsSearch(raw: Record<string, unknown>): EstateAlertsSearch {
  const page = Number(raw.page);
  return {
    ...(typeof raw.cluster === 'string' && raw.cluster ? { cluster: raw.cluster } : {}),
    ...(Number.isFinite(page) && page > 1 ? { page: Math.floor(page) } : {}),
  };
}
