/** The Requests page's navigable state. */
export interface RequestsSearch {
  /** Those already answered or withdrawn instead of the open ones. */
  closed?: true;
  page?: number;
  /** The open request's id. */
  open?: number;
  /** The cluster a new request is being written for: its dialog is open. */
  ask?: string;
  /** The kind the dialog starts on. */
  kind?: string;
  /** The dialog starts on access to what is there already. */
  access?: true;
  /** The name the dialog starts on. */
  name?: string;
}

const wholeAbove = (value: unknown, least: number) => {
  const n = Number(value);
  return Number.isSafeInteger(n) && n > least ? n : undefined;
};

export function validateRequestsSearch(raw: Record<string, unknown>): RequestsSearch {
  const out: RequestsSearch = {};
  if (raw.closed === true) out.closed = true;
  const page = wholeAbove(raw.page, 1);
  if (page) out.page = page;
  const open = wholeAbove(raw.open, 0);
  if (open) out.open = open;
  if (typeof raw.ask === 'string') out.ask = raw.ask;
  if (typeof raw.kind === 'string' && raw.kind) out.kind = raw.kind;
  if (raw.access === true) out.access = true;
  if (typeof raw.name === 'string' && raw.name) out.name = raw.name;
  return out;
}
