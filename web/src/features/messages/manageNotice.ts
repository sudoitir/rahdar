import { createContext } from 'react';

/**
 * The id of the page's one "View only" notice, when the page shows one. The Dead letters page says once, at the top,
 * which permission its changes need, instead of a "Why?" beside each of a dozen disabled controls.
 */
export const ManageNoticeContext = createContext<string | null>(null);
