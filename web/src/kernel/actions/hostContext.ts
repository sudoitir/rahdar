import { createContext, useContext } from 'react';

import type { ActionHost } from './types.ts';

export const HostContext = createContext<ActionHost | null>(null);

/** The action host of the surrounding layout: the cluster's, or the shell's on an estate page. */
export function useActionHost(): ActionHost {
  const host = useContext(HostContext);
  if (!host) throw new Error('useActionHost needs an ActionHostProvider above it');
  return host;
}
