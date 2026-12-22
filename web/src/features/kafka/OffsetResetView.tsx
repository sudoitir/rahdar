import { useEffect, useRef, useState } from 'react';
import { Box, Group, MultiSelect, Select, Stack, Text, TextInput } from '@mantine/core';
import { DateTimePicker } from '@mantine/dates';
import { useDebouncedCallback } from '@mantine/hooks';
import { Link, useNavigate, useParams, useSearch } from '@tanstack/react-router';

import { operationOf } from '../../kernel/api/request.ts';
import { useOperation } from '../../kernel/operations/api.ts';
import { instantOfWallClock, useDisplayZone, wallClockOf } from '../../kernel/time/timezone.ts';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { FieldRow } from '../../ui/FieldRow.tsx';
import { heldOf, operationPath } from '../../ui/held.ts';
import { HoldToConfirm } from '../../ui/HoldToConfirm.tsx';
import linkClasses from '../../ui/InlineLink.module.css';
import { LoadingState } from '../../ui/LoadingState.tsx';
import { Notice } from '../../ui/Notice.tsx';
import { notify, type ActionVerb } from '../../ui/notify.ts';
import { Page } from '../../ui/Page.tsx';
import { PageHeader } from '../../ui/PageHeader.tsx';
import { Section } from '../../ui/Section.tsx';
import { Stat } from '../../ui/Stat.tsx';
import { useGroup, useOffsetPlan, useResetOffsets, type GroupDetail, type ResetOutcome } from './api.ts';
import type { ResetPreview, ResetRequest, ResetTarget } from './api.ts';
import { useResetGate } from './resetGate.ts';
import { PartialReset, plural, RefusalNotice, ResetPlan } from './resetParts.tsx';
import type { ResetSearch } from './search.ts';
import { formatNumber } from '../../ui/number.ts';

const RESET: ActionVerb = { verb: 'Reset', past: 'Reset', progressive: 'Resetting' };

const TARGETS: { value: NonNullable<ResetSearch['to']>; label: string }[] = [
  { value: 'earliest', label: 'The earliest offset' },
  { value: 'latest', label: 'The latest offset' },
  { value: 'time', label: 'A time' },
  { value: 'offset', label: 'An offset' },
];

/** How often the group is read after a reset, while the operator waits for its consumers. */
const FOLLOW_EVERY_MS = 3_000;

const TYPING_MS = 400;

/** More partitions than this may not fit in the one operation that puts them back, so nothing is promised. */
const ONE_STEP = 2_000;

const groupPath = (clusterId: string, group: string) =>
  `/clusters/${clusterId}/kafka/groups/${encodeURIComponent(group)}`;

const needsValue = (to: ResetTarget | undefined) => to === 'time' || to === 'offset';

/**
 * Resets the offsets of a group: where to move, what each partition would skip or read again, and a hold to confirm. The
 * choice is in the address, so a colleague opens the same preview. Afterwards the page follows the group until its
 * consumers are back.
 */
export function OffsetResetView() {
  const { clusterId, group: groupId } = useParams({ strict: false }) as { clusterId: string; group: string };
  const search = useSearch({ strict: false }) as ResetSearch;
  const group = useGroup(clusterId, groupId, search.done ? FOLLOW_EVERY_MS : undefined);
  const gate = useResetGate(clusterId, group.data);
  const done = useResetDone(search.done, groupId);

  let content;
  if (group.isError && !group.data) {
    content = <ErrorState error={group.error} onRetry={() => void group.refetch()} />;
  } else if (!group.data) {
    content = <LoadingState label="Loading the group" blockSize="12rem" />;
  } else if (search.done && done === undefined) {
    content = <LoadingState label="Loading what ran" blockSize="12rem" />;
  } else if (search.done && done) {
    content = <Follow clusterId={clusterId} group={group.data} operation={search.done} />;
  } else if (gate.kind === 'blocked') {
    content = (
      <Notice tone="info" title="You cannot reset these offsets">
        {gate.reason}
      </Notice>
    );
  } else {
    content = <Reset clusterId={clusterId} group={group.data} search={search} />;
  }
  return (
    <Page>
      <PageHeader
        title={`Reset the offsets of ${groupId}`}
        meta={
          <Link to={groupPath(clusterId, groupId)} className={linkClasses.link}>
            Back to the group
          </Link>
        }
        description={
          search.done && done
            ? undefined
            : 'Skipped records are never read by this group; repeated ones are processed twice.'
        }
      />
      {content}
    </Page>
  );
}

/** Whether the operation the address names moved this group's offsets: undefined until it is known. */
function useResetDone(id: string | undefined, groupId: string): boolean | undefined {
  const operation = useOperation(id ?? '', id !== undefined);
  if (id === undefined || operation.isError) return false;
  if (!operation.data) return undefined;
  const { type, state } = operation.data.operation;
  const ofGroup = operation.data.display.some((row) => row.label === 'Group' && row.to === groupId);
  return type === 'subscription.seek' && ofGroup && (state === 'SUCCEEDED' || state === 'PARTIAL');
}

function Reset({ clusterId, group, search }: Readonly<{ clusterId: string; group: GroupDetail; search: ResetSearch }>) {
  const navigate = useNavigate();
  const topics = group.topics.filter((t) => !t.deleted).map((t) => t.topic);
  const chosen = search.topics?.filter((topic) => topics.includes(topic)) ?? topics;
  const { to, value } = search;
  const [typing, setTyping] = useState(false);
  const [stale, setStale] = useState(false);
  const [partial, setPartial] = useState<ResetOutcome | null>(null);
  const reset = useResetOffsets(clusterId, group.id);

  const ready = to !== undefined && chosen.length > 0 && (!needsValue(to) || value !== undefined);
  // The server's "all" includes a deleted topic the group still has offsets on, which cannot be moved.
  const all = chosen.length === topics.length && topics.length === group.topics.length;
  const asked: ResetRequest | null = ready && !typing ? { topics: all ? undefined : chosen, to, value } : null;
  // Once it stopped part way, what it would move has changed and what matters is what it did.
  const plan = useOffsetPlan(clusterId, group.id, partial ? null : asked);
  // A plan whose last read failed is not what the reset would do now.
  const shown = asked && !partial && !plan.isError ? plan.data : undefined;

  const choose = (patch: Partial<ResetSearch>) => {
    // What is running is still running: its outcome must not be lost to a new choice.
    if (reset.isPending) return;
    setTyping(false);
    setStale(false);
    setPartial(null);
    reset.reset();
    void navigate({ to: '.', replace: true, search: (prev: ResetSearch) => ({ ...prev, ...patch }) });
  };

  const run = () => {
    if (!shown || !asked) return;
    reset.mutate(
      { ...asked, etag: shown.etag },
      {
        onSuccess: (outcome) => {
          if (outcome.failure) {
            setPartial(outcome);
            return;
          }
          const operation = operationOf(outcome);
          void navigate(
            operation
              ? { to: '.', replace: true, search: { done: operation } }
              : { to: groupPath(clusterId, group.id), replace: true },
          );
        },
        onError: (error) => {
          if (error.status === 412) {
            setStale(true);
            void plan.refetch();
            return;
          }
          const held = heldOf(error);
          if (error.status === 409 || error.status === 400) return;
          notify.settle(error, {
            action: RESET,
            subject: `the offsets of ${group.id}`,
            cause: error.message,
            next: 'Check the audit log for what ran, then try again.',
          });
          if (held) void navigate({ to: operationPath(held.id) });
        },
      },
    );
  };

  if (topics.length === 0) {
    return (
      <Notice tone="info" title="Nothing to reset">
        This group holds no offset on a topic that still exists.
      </Notice>
    );
  }
  const refusal = reset.error && (reset.error.status === 409 || reset.error.status === 400) ? reset.error : null;
  return (
    <>
      <Section title="Where to move">
        <FieldRow>
          <MultiSelect
            label="Topics"
            disabled={reset.isPending}
            data={topics}
            value={chosen}
            error={chosen.length === 0 ? 'Choose at least one topic.' : null}
            onChange={(next) => choose({ topics: next.length === topics.length ? undefined : next })}
            clearable={false}
          />
          <Select
            label="Move to"
            disabled={reset.isPending}
            data={TARGETS}
            placeholder="Choose a position"
            allowDeselect={false}
            value={to ?? null}
            onChange={(next) => choose({ to: next as ResetSearch['to'], value: undefined })}
          />
          {to === 'offset' ? (
            <OffsetField
              disabled={reset.isPending}
              value={value}
              onTyping={() => setTyping(true)}
              onValue={(next) => choose({ value: next })}
            />
          ) : null}
          {to === 'time' ? (
            <TimeField disabled={reset.isPending} value={value} onValue={(next) => choose({ value: next })} />
          ) : null}
        </FieldRow>
      </Section>
      {partial ? <PartialReset outcome={partial} operation={operationOf(partial)} /> : null}
      {partial || !ready ? null : (
        <Section title="What moves">
          <Stack gap="md">
            {stale ? (
              <Notice tone="warning" title="The group changed, so nothing was moved">
                This is what the reset would do now. Read it again, then confirm.
              </Notice>
            ) : null}
            {refusal ? <RefusalNotice error={refusal} /> : null}
            <Plan
              plan={shown}
              error={plan.error}
              reading={plan.isFetching || typing}
              onRetry={() => void plan.refetch()}
            />
          </Stack>
          {shown && !shown.blocked ? (
            <Confirm plan={shown} reading={plan.isFetching} pending={reset.isPending} onConfirm={run} />
          ) : null}
        </Section>
      )}
    </>
  );
}

function Plan({
  plan,
  error,
  reading,
  onRetry,
}: Readonly<{ plan: ResetPreview | undefined; error: Error | null; reading: boolean; onRetry: () => void }>) {
  if (plan) return <ResetPlan plan={plan} />;
  if (error && !reading) return <ErrorState variant="inline" error={error} onRetry={onRetry} />;
  return <LoadingState label="Reading what would move" blockSize="12rem" />;
}

function Confirm({
  plan,
  reading,
  pending,
  onConfirm,
}: Readonly<{ plan: ResetPreview; reading: boolean; pending: boolean; onConfirm: () => void }>) {
  const refused = plan.partitions.filter((partition) => partition.refused).length;
  const movable = plan.partitions.length - refused;
  const without = plan.partitions.filter((partition) => partition.current == null).length;
  let blocked: string | undefined;
  if (refused > 0)
    blocked = `${plural(refused, 'partition')} cannot move there. Choose another position or other topics.`;
  else if (movable === 0) blocked = 'There is nothing to move.';
  return (
    <Box maw="24rem">
      <Stack gap="xs">
        <Text size="sm">
          {plan.partitions.length <= ONE_STEP ? 'You can put the offsets back afterwards.' : null}
          {without > 0
            ? ` ${plural(without, 'partition')} had none, so ${without === 1 ? 'it stays' : 'they stay'}.`
            : ''}
        </Text>
        <HoldToConfirm
          label={`Reset ${plural(movable, 'partition')}`}
          loading={pending}
          disabled={blocked !== undefined || reading}
          disabledHint={blocked ?? 'Reading the group again…'}
          onConfirm={onConfirm}
        />
      </Stack>
    </Box>
  );
}

/** An offset as it is typed; what is not a whole number never reaches the address. */
function OffsetField({
  disabled,
  value,
  onTyping,
  onValue,
}: Readonly<{
  disabled: boolean;
  value?: string;
  onTyping: () => void;
  onValue: (value: string | undefined) => void;
}>) {
  const [text, setText] = useState(value ?? '');
  const [left, setLeft] = useState(false);
  const settle = useDebouncedCallback((next: string) => onValue(/^\d+$/.test(next) ? next : undefined), TYPING_MS);
  const wrong = !/^\d+$/.test(text.trim());
  return (
    <TextInput
      label="Offset"
      disabled={disabled}
      inputMode="numeric"
      value={text}
      error={wrong && (left || text !== '') ? 'Enter a whole number, such as 120.' : null}
      onBlur={() => setLeft(true)}
      onChange={(event) => {
        setText(event.currentTarget.value);
        onTyping();
        settle(event.currentTarget.value.trim());
      }}
    />
  );
}

function TimeField({
  disabled,
  value,
  onValue,
}: Readonly<{ disabled: boolean; value?: string; onValue: (value: string | undefined) => void }>) {
  const zone = useDisplayZone();
  return (
    <DateTimePicker
      label={`Time (${zone})`}
      disabled={disabled}
      placeholder="DD MMM YYYY HH:mm:ss"
      valueFormat="DD MMM YYYY HH:mm:ss"
      withSeconds
      value={value ? wallClockOf(new Date(value)) : null}
      onChange={(next) => onValue(next ? instantOfWallClock(next)?.toISOString() : undefined)}
    />
  );
}

/** After the reset: whether the consumers came back, and how far behind they are. */
function Follow({
  clusterId,
  group,
  operation,
}: Readonly<{ clusterId: string; group: GroupDetail; operation: string }>) {
  const members = group.members.length;
  const lags = group.topics.filter((t) => !t.deleted).flatMap((t) => t.partitions.map((p) => p.lag));
  const behind = lags.reduce<number>((sum, lag) => sum + (lag ?? 0), 0);
  const unread = lags.filter((lag) => lag == null).length;
  const [before, setBefore] = useState(behind);
  const result = useRef<HTMLElement>(null);
  // The button that was held is gone; focus goes to what it did.
  useEffect(() => result.current?.focus({ preventScroll: true }), []);
  // What the group has worked off since the page opened is the sign that it reads again; a member alone is not.
  useEffect(() => setBefore((most) => Math.max(most, behind)), [behind]);
  return (
    <Section title="Offsets moved" ref={result} tabIndex={-1}>
      <Stack gap="md">
        {/* Only the state is announced: the figures below it change every few seconds. */}
        <Text size="sm" aria-live="polite">
          {followed(members, before > behind)}
        </Text>
        <Group gap="xl" align="flex-start">
          <Stat label="Members" value={formatNumber(members)} />
          <Stat
            label="Records behind"
            value={formatNumber(behind)}
            caveat={
              [
                before > behind ? `${formatNumber(before - behind)} fewer than before` : null,
                unread > 0 ? `${plural(unread, 'partition')} not known` : null,
              ]
                .filter(Boolean)
                .join(', ') || undefined
            }
          />
        </Group>
      </Stack>
      <Text size="sm">
        <Link to={operationPath(operation)} className={linkClasses.link}>
          Put it back, or see what ran
        </Link>
        {' · '}
        <Link to={groupPath(clusterId, group.id)} className={linkClasses.link}>
          Open the group
        </Link>
      </Text>
    </Section>
  );
}

function followed(members: number, working: boolean): string {
  if (members === 0) return 'Waiting for a member to join. Start the consumers again.';
  if (working) return 'The group is reading again.';
  return `${plural(members, 'member')} joined. Waiting for the group to read.`;
}
