import { createContext } from 'react';

/** Whether the pane of the `Split` around a list is drawn now; null outside one. A list whose pane shows moves it along. */
export const PaneShown = createContext<(() => boolean) | null>(null);
