import { useMemo, useState } from 'react';
import { Button, Textarea } from '@mantine/core';

import type { ApiError } from '../../kernel/api/request.ts';
import { absoluteLabel, clockLabel } from '../../kernel/time/time.ts';
import { useDisplayZone } from '../../kernel/time/timezone.ts';
import { LoadingState } from '../../ui/LoadingState.tsx';
import { formatNumber } from '../../ui/number.ts';
import { PermissionGate } from '../../ui/PermissionGate.tsx';
import type { GateVerdict } from '../../ui/permissionGate.ts';
import { Section } from '../../ui/Section.tsx';
import { AROUND, useChangesAround, useEventsAround, type AlertDetailView } from './api.ts';
import classes from './AlertPage.module.css';
import { BEFORE_MS, timeline, type Moment } from './timeline.ts';

const FAILED = ' (failed)';

/** What could not be read of what happened, or was cut, in words; nothing when it is all there. */
function gaps(changes: Source, events: Source): string[] {
  const out: string[] = [];
  for (const [what, source] of [
    ['Changes', changes],
    ['Broker events', events],
  ] as const) {
    if (source.error?.status === 403) out.push(`${what} are not shown: you may not read them on this cluster.`);
    else if (source.error && source.error.status !== 404) out.push(`${what} could not be read.`);
    else if (source.data?.hasNext) out.push(`${what}: only the last ${AROUND} are shown.`);
  }
  return out;
}

type Source = Readonly<{ error: ApiError | null; data?: { hasNext: boolean } }>;

function Entry({ moment }: Readonly<{ moment: Moment }>) {
  return (
    <li className={classes.moment} data-kind={moment.kind}>
      <time dateTime={moment.at} title={absoluteLabel(moment.at)} className={classes.at}>
        {clockLabel(moment.at)}
      </time>
      <div>
        <span className={classes.what}>
          {moment.what}
          {moment.failed ? FAILED : ''}
        </span>
        {moment.times ? <span className={classes.who}>, {formatNumber(moment.times)} times</span> : null}
        {moment.who ? <span className={classes.who}> by {moment.who}</span> : null}
        {moment.note ? <p className={classes.note}>{moment.note}</p> : null}
      </div>
    </li>
  );
}

/** What happened from an hour before the alert until it ended, and what people wrote; new words go at its end. */
export function AlertTimeline({
  detail,
  gate,
  saving,
  onNote,
}: Readonly<{
  detail: AlertDetailView;
  /** Whether the viewer may write a note, and why not. */
  gate: GateVerdict;
  saving: boolean;
  /** Resolves true when the note is kept, so its field is emptied only then. */
  onNote: (text: string) => Promise<boolean>;
}>) {
  useDisplayZone();
  const { alert } = detail;
  const clusterId = alert.clusterId ?? undefined;
  const from = new Date(Date.parse(alert.startedAt) - BEFORE_MS).toISOString();
  // While it fires the window has no end of its own: a far one keeps the request the same between refreshes.
  const to = alert.resolvedAt ?? new Date(Date.parse(alert.startedAt) + 365 * 24 * BEFORE_MS).toISOString();
  const changes = useChangesAround(clusterId, from, to, !alert.resolvedAt);
  const events = useEventsAround(clusterId, from, to, !alert.resolvedAt);
  const moments = useMemo(
    () => timeline(detail, changes.data?.data ?? [], events.data?.data ?? []),
    [detail, changes.data, events.data],
  );
  const [text, setText] = useState('');
  const [missing, setMissing] = useState(false);
  const reading = clusterId !== undefined && (changes.isPending || events.isPending);

  return (
    <Section title="What happened">
      {reading ? <LoadingState label="Reading what happened" blockSize="6rem" /> : null}
      <ol className={classes.timeline}>
        {moments.map((m) => (
          <Entry key={m.key} moment={m} />
        ))}
      </ol>
      {gaps(changes, events).map((gap) => (
        <p key={gap} className={classes.gap}>
          {gap}
        </p>
      ))}
      <form
        className={classes.compose}
        onSubmit={(event) => {
          event.preventDefault();
          const note = text.trim();
          setMissing(note === '');
          if (note) void onNote(note).then((kept) => (kept ? setText('') : undefined));
        }}
      >
        <Textarea
          label="Add a note"
          value={text}
          onChange={(event) => {
            setText(event.currentTarget.value);
            setMissing(false);
          }}
          error={missing ? 'Write the note first.' : undefined}
          autosize
          minRows={2}
          maxRows={8}
          maxLength={4000}
          disabled={gate.kind === 'blocked'}
        />
        <PermissionGate verdict={gate} what="adding a note">
          <Button type="submit" variant="default" loading={saving} disabled={gate.kind === 'blocked'}>
            Add note
          </Button>
        </PermissionGate>
      </form>
    </Section>
  );
}
