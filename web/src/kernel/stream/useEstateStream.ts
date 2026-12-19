import { useEffect, useRef } from 'react';
import { useQueryClient } from '@tanstack/react-query';

import { offerPing } from '../time/time.ts';
import type { TopicHandler } from '../feature.ts';
import { useFeatures } from '../features.ts';
import { backoff, EVICTED, OFFLINE_AFTER, onReconnectNow, PING, RECONNECT, RESYNC, SILENCE_MS } from './sse.ts';
import { publish } from './streamStatus.ts';
import { invalidate } from './useClusterStream.ts';

/**
 * What an estate frame says: the cluster its envelope `{topic,clusterId,ts[,data]}` names (an empty string when it
 * names none) and the payload a handler sees. A frame with a `data` member hands over that member as JSON text, the
 * string a cluster stream's handler gets; a signal, or any other text, is handed over as it is.
 */
function unwrap(raw: string): { clusterId: string; data: string } {
  try {
    const parsed: unknown = JSON.parse(raw);
    if (parsed && typeof parsed === 'object' && 'clusterId' in parsed && typeof parsed.clusterId === 'string') {
      return { clusterId: parsed.clusterId, data: 'data' in parsed ? JSON.stringify(parsed.data) : raw };
    }
  } catch {
    // Not JSON: a handler that wants the payload reads `data`.
  }
  return { clusterId: '', data: raw };
}

/**
 * The one `EventSource` of a page outside any cluster, for the plugins that keep an estate page live. It carries the
 * topics the enabled features list in `estateStreamTopics`, from every cluster the viewer may see, and opens nothing
 * when no feature lists one. A frame goes to its feature's handler with the `clusterId` its envelope names.
 *
 * It reconnects, treats silence as failure and reports into the shared status store exactly as
 * `useClusterStream` does. The server keeps no history for it: `resync`, or the first connection after a failure,
 * invalidates the query prefix `[feature.id]` of every feature that listens, which is why an estate query key starts
 * with the plugin's id.
 *
 * Once a connection has opened it keeps reconnecting with capped backoff for as long as the page is mounted, and shows
 * `offline` after `OFFLINE_AFTER` failures in a row, as `useClusterStream` does: a restart of the server must not
 * leave a tab that is being watched offline. A stream that has never opened since the topics last changed is
 * different: a browser cannot see why it failed, and the usual cause is a refusal (400 once no plugin declares the
 * topics) that no retry mends. After `OFFLINE_AFTER` such failures it stops, and reopens when its tab is next used or
 * the topics change. A stream the server ended with `evicted` waits for its tab to be used in the same way.
 */
export function useEstateStream(): void {
  const qc = useQueryClient();
  const features = useFeatures();

  const topicKey = [...new Set(features.flatMap((feature) => Object.keys(feature.estateStreamTopics ?? {})))]
    .sort((a, b) => a.localeCompare(b))
    .join(',');
  const listeners = features
    .filter((feature) => Object.keys(feature.estateStreamTopics ?? {}).length > 0)
    .map((feature) => feature.id)
    .sort((a, b) => a.localeCompare(b))
    .join(',');

  // Read when a frame arrives rather than subscribed to, so a rebuilt feature list does not reconnect the stream.
  const handlers = useRef<Record<string, TopicHandler>>({});
  const owners = useRef<string[]>([]);
  useEffect(() => {
    handlers.current = Object.assign({}, ...features.map((feature) => feature.estateStreamTopics ?? {}));
    owners.current = listeners === '' ? [] : listeners.split(',');
  });

  useEffect(() => {
    if (topicKey === '') return;
    const wanted = topicKey.split(',');
    const owner = Symbol('estate-stream');
    publish(owner, 'connecting');
    let failures = 0;
    let refetchOnOpen = false;
    /** Whether a connection has opened since these topics were chosen: one that has not may be a refused request. */
    let everOpened = false;
    let closed = false;
    let source: EventSource | null = null;
    let retry: ReturnType<typeof setTimeout> | undefined;
    let watchdog: ReturnType<typeof setTimeout> | undefined;
    let resume: (() => void) | null = null;

    const stopWaiting = () => {
      if (!resume) return;
      document.removeEventListener('visibilitychange', resume);
      window.removeEventListener('focus', resume);
      resume = null;
    };

    const refetchAll = () => {
      for (const id of owners.current) invalidate(qc, [id]);
    };

    const heard = () => {
      if (watchdog) clearTimeout(watchdog);
      watchdog = setTimeout(() => {
        source?.close();
        fail();
      }, SILENCE_MS);
    };

    /** Stay closed until the tab is used again: the same wait for a stream that was ended and for one that is refused. */
    const waitForUse = () => {
      publish(owner, 'offline');
      resume = () => {
        if (document.visibilityState !== 'visible') return;
        stopWaiting();
        failures = 0;
        refetchOnOpen = true;
        publish(owner, 'connecting');
        connect();
      };
      document.addEventListener('visibilitychange', resume);
      window.addEventListener('focus', resume);
    };

    const fail = () => {
      if (closed) return;
      failures += 1;
      refetchOnOpen = true;
      if (!everOpened && failures >= OFFLINE_AFTER) {
        // An EventSource cannot see why it failed, and an open that never succeeds is most likely a refusal (400,
        // after a plugin was deactivated) that no retry mends: stop, and try again when the tab is used or the
        // topics change. After one success a failure is an outage, and the retries go on.
        waitForUse();
        return;
      }
      publish(owner, failures >= OFFLINE_AFTER ? 'offline' : 'reconnecting');
      retry = setTimeout(() => {
        retry = undefined;
        connect();
      }, backoff(failures));
    };

    const connect = () => {
      if (closed) return;
      // A last event id is not kept: the server answers a reconnect with `resync` and no replay.
      source = new EventSource(`/api/v1/estate/stream?topics=${encodeURIComponent(topicKey)}`);
      heard();

      source.onopen = () => {
        everOpened = true;
        failures = 0;
        publish(owner, 'live');
        heard();
        if (refetchOnOpen) {
          refetchOnOpen = false;
          refetchAll();
        }
      };

      source.addEventListener(RECONNECT, () => {
        // Not a failure: the server asked. Nothing is replayed, so what was missed in the gap is refetched.
        source?.close();
        failures = 0;
        refetchOnOpen = true;
        connect();
      });

      source.addEventListener(EVICTED, () => {
        // A newer tab took this one's place. Reconnect once this tab is used again, or the tabs would keep
        // closing each other.
        source?.close();
        if (watchdog) clearTimeout(watchdog);
        waitForUse();
      });

      source.addEventListener(RESYNC, () => {
        heard();
        refetchAll();
      });

      source.addEventListener(PING, (e) => {
        heard();
        offerPing((e as MessageEvent).data);
      });

      for (const topic of wanted) {
        source.addEventListener(topic, (e) => {
          heard();
          const { clusterId, data } = unwrap((e as MessageEvent<string>).data);
          handlers.current[topic]?.({
            clusterId,
            data,
            invalidate: (queryKey) => invalidate(qc, queryKey),
          });
        });
      }

      source.onerror = () => {
        source?.close();
        if (watchdog) clearTimeout(watchdog);
        fail();
      };
    };

    connect();
    // "Retry now": a stream backing off connects at once, and one waiting for its tab to be used stops waiting.
    const stopListening = onReconnectNow(() => {
      if (closed) return;
      if (resume) {
        resume();
        return;
      }
      if (retry === undefined) return;
      clearTimeout(retry);
      retry = undefined;
      connect();
    });
    return () => {
      closed = true;
      stopListening();
      stopWaiting();
      if (retry) clearTimeout(retry);
      if (watchdog) clearTimeout(watchdog);
      source?.close();
      publish(owner, null);
    };
  }, [topicKey, qc]);
}
