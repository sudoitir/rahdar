/**
 * The search a route keeps without knowing its keys: string and number values stay, anything else (an array, an
 * object, a boolean, a null) is dropped. The Dashboard's own parser, in its feature, validates the values.
 */
export function keepScalarParams(raw: Record<string, unknown>): Record<string, string | number> {
  const out: Record<string, string | number> = {};
  for (const [key, value] of Object.entries(raw)) {
    if (typeof value === 'string' || (typeof value === 'number' && Number.isFinite(value))) out[key] = value;
  }
  return out;
}

/** A listing's navigable state: filter, sort and page live in the URL, not in local state (non-negotiable #9). */
export interface ResourceSearch {
  q?: string;
  sort?: string;
  page?: number;
  /** The name the page's create form is open with. */
  create?: string;
  /** The kind it is to be. */
  createKind?: string;
}

export function validateResourceSearch(raw: Record<string, unknown>): ResourceSearch {
  const out: ResourceSearch = {};
  if (typeof raw.q === 'string' && raw.q) out.q = raw.q;
  if (typeof raw.sort === 'string' && raw.sort) out.sort = raw.sort;
  const page = Number(raw.page);
  if (Number.isFinite(page) && page > 1) out.page = Math.floor(page);
  if (typeof raw.create === 'string' && raw.create) out.create = raw.create;
  if (typeof raw.createKind === 'string' && raw.createKind) out.createKind = raw.createKind;
  return out;
}
