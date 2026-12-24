import { useEffect } from 'react';
import { useQuery } from '@tanstack/react-query';

import { preferenceKey } from '../auth/api.ts';
import { onStored } from '../../ui/stored.ts';
import { adopt, claim, keepChange, readPreferences, sendUnsent } from './preferences.ts';

/** Long enough to take a dragged column as one change. */
const SETTLE_MS = 800;
/** What the console waits for the account's layout before it is drawn from this browser's copy. */
const READ_MS = 1500;

/**
 * Keeps the browser's copy of the account's preferences and the server's the same. The shell waits for `isLoading`, so
 * a table is drawn once, the way the account left it. A slow or failed read is not an error: the copy is used, and an
 * answer that comes later is not put under tables already on screen. A change made in another browser shows at the next
 * load.
 */
export function usePreferences(userId: string | undefined) {
  const query = useQuery({
    queryKey: [...preferenceKey, userId],
    enabled: userId !== undefined,
    staleTime: Infinity,
    gcTime: Infinity,
    networkMode: 'always',
    queryFn: async () => {
      claim(userId!);
      try {
        const preferences = await readPreferences(AbortSignal.timeout(READ_MS));
        if (preferences.userId === userId) adopt(preferences);
      } catch {
        // The browser's copy it is.
      }
      return true;
    },
  });

  const ready = query.isSuccess;
  useEffect(() => {
    if (!userId || !ready) return;
    let timer: ReturnType<typeof setTimeout> | undefined;
    const soon = () => {
      clearTimeout(timer);
      // A failed send is tried again with the next change and at the next load: nothing to interrupt anyone for.
      timer = setTimeout(() => void sendUnsent(userId).catch(() => {}), SETTLE_MS);
    };
    soon();
    const stop = onStored((key) => {
      if (keepChange(userId, key)) soon();
    });
    return () => {
      stop();
      clearTimeout(timer);
    };
  }, [userId, ready]);
  return query;
}
