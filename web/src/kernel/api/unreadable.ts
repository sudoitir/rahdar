import { ApiError } from './request.ts';

/** What of a query decides whether its page still has something true to show. */
interface Read {
  isError: boolean;
  error: unknown;
  data: unknown;
}

/** Signed out, no longer allowed, gone: what was read before is not to be shown any more. */
const WITHDRAWN = [401, 403, 404, 410];

/**
 * Whether a failed read leaves nothing to show, so that the failure takes the content's place. A refresh that merely
 * failed does not: the last values stay, under `NotRefreshed`. Access that was taken away, and a thing that is gone, do.
 */
export function unreadable({ isError, error, data }: Read): boolean {
  if (!isError) return false;
  return data === undefined || (error instanceof ApiError && WITHDRAWN.includes(error.status));
}
