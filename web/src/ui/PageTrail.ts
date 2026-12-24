import { createContext, type ReactNode } from 'react';

/**
 * The trail a page's `PageHeader` draws above its h1 (the breadcrumb). The application shell provides it,
 * so `ui/` imports nothing of the app and a header outside the shell (a plugin's test, the gallery) draws none.
 */
export const PageTrail = createContext<ReactNode>(null);

/**
 * Where a page's `PageHeader` puts what is wrong with the place the page is in: on the title's own line, so a fault that
 * starts or ends moves nothing. `host` is that place once the header is drawn; without a provider there is none.
 */
export const PageStatus = createContext<{ host: HTMLElement | null; setHost: (host: HTMLElement | null) => void }>({
  host: null,
  setHost: () => {},
});

/** What a page's `PageHeader` draws right after the title: the shell's control for the page's saved views. */
export const PageViews = createContext<ReactNode>(null);
