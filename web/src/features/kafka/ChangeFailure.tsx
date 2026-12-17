import { useEffect, useRef } from 'react';

import { CauseText } from './causeWords.tsx';
import { Notice } from '../../ui/Notice.tsx';
import type { ApiError } from '../../kernel/api/request.ts';

/** Who answered a refusal: the system the problem names, else the one the request was sent to. */
export type Refuser = 'Kafka Connect' | 'The Kafka cluster' | 'Rahdar';

const BROKER_SLUGS = /^(invalid-quota|quotas-unavailable|acls-unavailable|invalid-config|kafka-stale|read-only)$/;

/**
 * The system that refused, by the problem's type: a Connect problem names Kafka Connect, a broker one names the cluster, a
 * problem of Rahdar's own (a permission, a held request, a stale review) names Rahdar. A type that says nothing falls to
 * the system the change was sent to, so a failure is never put on the wrong one.
 */
export function refusedBy(error: ApiError, sentTo: Refuser): Refuser {
  // The server names it when it knows: `system` is "kafka-connect" or "kafka-broker".
  const system = error.problem.system;
  if (system === 'kafka-connect') return 'Kafka Connect';
  if (system === 'kafka-broker') return 'The Kafka cluster';
  const slug = error.type.split('/').pop() ?? '';
  if (/^connect/.test(slug)) return 'Kafka Connect';
  if (error.brokerErrorKind || BROKER_SLUGS.test(slug)) return 'The Kafka cluster';
  if (error.status === 401 || error.status === 403 || error.status === 412 || error.status === 429) return 'Rahdar';
  return sentTo;
}

/** What a failed apply says in its dialog: who did not apply it, the cause in the system's own words, and that nothing ran. */
export function ChangeFailure({
  error,
  sentTo,
  nothingRan = true,
}: Readonly<{ error: ApiError; sentTo: Refuser; nothingRan?: boolean }>) {
  const who = refusedBy(error, sentTo);
  const ref = useRef<HTMLDivElement>(null);
  // The dialog scrolls to its hold: a refusal that arrives above it is brought into view.
  useEffect(() => {
    ref.current?.scrollIntoView?.({ block: 'center' });
  }, [error]);
  return (
    <div ref={ref}>
      <Notice tone="danger" title={`${who} did not apply the change`}>
        <div>
          <CauseText raw={error.message} />
        </div>
        {nothingRan ? <div>Nothing was changed. Review again before trying it.</div> : null}
      </Notice>
    </div>
  );
}
