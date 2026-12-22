import { Button, Group, Stack, Text } from '@mantine/core';

import { ErrorState } from '../../ui/ErrorState.tsx';
import { Notice } from '../../ui/Notice.tsx';
import { StatusBadge } from '../../ui/StatusBadge.tsx';
import { MAX_FOLLOW_ROWS, type LogTail } from './useLogTail.ts';
import { formatNumber } from '../../ui/number.ts';

const count = formatNumber;
const records = (value: number) => `${count(value)} record${value === 1 ? '' : 's'}`;

/** The most gaps said one by one; the rest are counted. */
const GAPS_SHOWN = 3;

/** A refusal for a topic with more partitions than one tail follows: the way out is one partition. */
const TOO_MANY = /tail follows at most/;

/** The partition the way out offers. */
const FIRST_PARTITION = 0;

/** What the tail is doing, in words, and the control that pauses it. A behind tail is never called live. */
function FollowLine({ tail, estimatedEnd }: Readonly<{ tail: LogTail; estimatedEnd: boolean }>) {
  let state: { tone: 'neutral' | 'info' | 'warning'; text: string };
  if (tail.status === 'connecting') state = { tone: 'neutral', text: 'Connecting' };
  else if (tail.paused)
    state = {
      tone: 'neutral',
      text: `Paused · ${count(tail.waiting)} waiting${tail.droppedWhilePaused ? ', older ones dropped' : ''}`,
    };
  else if (tail.behind.length > 0) state = { tone: 'warning', text: 'Behind' };
  else state = { tone: 'info', text: 'Following live' };
  return (
    <Group gap="sm" wrap="wrap" role="status" aria-label="Follow state">
      <StatusBadge tone={state.tone}>{state.text}</StatusBadge>
      {tail.status === 'following' ? (
        <Button size="compact-xs" variant="default" onClick={tail.paused ? tail.resume : tail.pause}>
          {tail.paused ? 'Resume' : 'Pause'}
        </Button>
      ) : null}
      <Text size="xs" c="dimmed">
        From the end of the log, in the order the server read it. No consumer group joins and no offset is committed.
        {estimatedEnd
          ? ' A stream with no committed offset has an end RabbitMQ can only estimate, so the first records may start a little before or after it.'
          : ''}
      </Text>
    </Group>
  );
}

function BehindNotice({ tail }: Readonly<{ tail: LogTail }>) {
  if (tail.behind.length === 0) return null;
  return (
    <Notice tone="warning" title="Not live">
      {tail.behind.map((b) => (
        <div key={b.partition}>{`Behind by ${records(b.lag)} on partition ${b.partition}`}</div>
      ))}
    </Notice>
  );
}

function GapNotice({ tail }: Readonly<{ tail: LogTail }>) {
  if (tail.gaps.length === 0) return null;
  const shown = tail.gaps.slice(-GAPS_SHOWN);
  const more = tail.gaps.length - shown.length;
  return (
    <Notice tone="warning" title="Records lost to retention">
      {shown.map((g) => (
        <div key={`${g.partition}:${g.from}`}>
          {`Retention removed ${records(g.lost)} on partition ${g.partition}, offsets ${count(g.from)}–${count(g.to)}`}
        </div>
      ))}
      {more > 0 ? <div>{`${count(more)} earlier gaps are not listed.`}</div> : null}
    </Notice>
  );
}

/**
 * What a followed log says above its rows: the state, a tail that is behind, retention gaps, the row bound, and a
 * failure with its way forward.
 */
export function FollowStatus({
  tail,
  onFollowPartition,
  estimatedEnd = false,
}: Readonly<{
  tail: LogTail;
  onFollowPartition: (partition: number) => void;
  /** The log's end is an estimate (a RabbitMQ stream with no committed offset), and the line says so. */
  estimatedEnd?: boolean;
}>) {
  if (tail.status === 'failed' && tail.error) {
    const refused = TOO_MANY.test(tail.error.message);
    return (
      <ErrorState
        error={tail.error}
        variant="inline"
        onRetry={tail.retry}
        actions={
          refused ? (
            <Button size="xs" variant="default" onClick={() => onFollowPartition(FIRST_PARTITION)}>
              {`Follow partition ${FIRST_PARTITION}`}
            </Button>
          ) : undefined
        }
      />
    );
  }
  return (
    <Stack gap="xs">
      {tail.status === 'disconnected' ? (
        <Notice
          tone="warning"
          title="The connection dropped"
          action={
            <Button size="xs" variant="default" onClick={tail.retry}>
              Retry
            </Button>
          }
        >
          Following stopped, and records written since may be missing here. Retry follows again from the end of the log.
        </Notice>
      ) : (
        <FollowLine tail={tail} estimatedEnd={estimatedEnd} />
      )}
      <BehindNotice tail={tail} />
      <GapNotice tail={tail} />
      {tail.discarding ? (
        <Text size="xs" c="dimmed">
          {`Showing the newest ${count(MAX_FOLLOW_ROWS)} records; older ones are dropped from this view.`}
        </Text>
      ) : null}
    </Stack>
  );
}
