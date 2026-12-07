import { createContext, type ReactNode } from 'react';

/**
 * The trail a page's `PageHeader` draws above its h1 (the breadcrumb). The application shell provides it,
 * so `ui/` imports nothing of the app and a header outside the shell (a plugin's test, the gallery) draws none.
 */
export const PageTrail = createContext<ReactNode>(null);
