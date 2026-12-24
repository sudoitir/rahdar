/** What the preference that names the view a page opens with starts with. */
export const DEFAULT_VIEW_PREFIX = 'as:view:default:';

/** Its key for a page. It has no slash, which the server refuses. */
export const defaultViewKey = (page: string) => DEFAULT_VIEW_PREFIX + page.replaceAll('/', '.');

export function defaultViewOf(page: string): string | undefined {
  try {
    return localStorage.getItem(defaultViewKey(page)) || undefined;
  } catch {
    return undefined;
  }
}
