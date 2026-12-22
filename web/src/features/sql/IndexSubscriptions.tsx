import { useMemo, useState, type ReactNode } from 'react';
import { Button, Code, Collapse, Group, NumberInput, SegmentedControl, Stack, Text, TextInput } from '@mantine/core';
import { IconChevronDown } from '@tabler/icons-react';
import { useParams } from '@tanstack/react-router';

import {
  useCreateIndexSubscription,
  useIndexSubscriptions,
  usePreviewIndexSubscription,
  type SqlCapturePreviewView,
  type SqlIndexSubscriptionRequest,
} from './api.ts';
import classes from './IndexSubscriptions.module.css';
import { nameOf } from '../../kernel/api/resourceId.ts';
import { useCan } from '../../kernel/auth/useCan.ts';
import { useClusters } from '../clusters/index.ts';
import { HoldToConfirm } from '../../ui/HoldToConfirm.tsx';
import { EmptyState } from '../../ui/EmptyState.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { heldOf } from '../../ui/held.ts';
import { ICON } from '../../ui/icons.ts';
import { LoadingState } from '../../ui/LoadingState.tsx';
import { notify, type ActionVerb } from '../../ui/notify.ts';
import { Notice } from '../../ui/Notice.tsx';
import { Section } from '../../ui/Section.tsx';
import { DataTable } from '../../ui/table/index.ts';
import { bytes } from './subscriptionFormat.ts';
import { subscriptionColumns } from './subscriptionColumns.ts';

/** The systems a capture can run on; each names its own objects, so the screen never describes another system's. */
type CaptureSystem = 'artemis' | 'activemq' | 'rabbitmq';

/** What a system's capture is made of, in its own words: the title, how it copies, and what stays on the broker. */
function captureWords(system: CaptureSystem, target: string): { title: string; how: ReactNode; stays: ReactNode } {
  switch (system) {
    case 'rabbitmq':
      return {
        title: 'This adds a stream and bindings to the cluster',
        how: (
          <>
            Rahdar will create a <strong>stream</strong> in the queue&apos;s virtual host and a <strong>binding</strong>{' '}
            from each exchange that routes to {target} to that stream, with the same routing key and arguments, so a
            message published through an exchange reaches the stream as well as the queue. Nothing is taken from the
            queue: the stream is read as a log from an offset Rahdar stores. A message published to the default exchange
            straight to the queue passes no binding, so it is not captured.
          </>
        ),
        stays: (
          <>
            The stream and its bindings survive a broker restart. Removing this subscription is what removes them;
            nothing else will. The preview below shows the permission change that keeps the stream readable by Rahdar
            alone: a user&apos;s read permission must not match <Code>rahdar.capture.*</Code>.
          </>
        ),
      };
    case 'activemq':
      return {
        title: 'This adds a mirror consumer queue on every live node',
        how: (
          <>
            Rahdar will create a <strong>consumer queue</strong> on <Code>VirtualTopic.Mirror.&lt;queue&gt;</Code> for{' '}
            {target}. The broker must run with <Code>useMirroredQueues</Code>: it then publishes every message sent to
            the queue on that topic, and its virtual topic delivers a copy to Rahdar&apos;s queue. The application keeps
            consuming the original undisturbed.
          </>
        ),
        stays: (
          <>
            The consumer queue persists across a broker restart. ActiveMQ Classic cannot drop the oldest copy, so a
            holding queue that passes its size bound is removed, and capture reports that it lost messages from then.
            Removing this subscription is what removes the queue; nothing else will. The preview below shows the broker
            configuration this relies on.
          </>
        ),
      };
    case 'artemis':
      return {
        title: 'This changes routing on every live node',
        how: (
          <>
            On each live node Rahdar will create a <strong>non-exclusive divert</strong> from {target}, a{' '}
            <strong>ring-bounded, non-durable subscription</strong> to hold the copies, an{' '}
            <strong>address setting</strong> that stops the broker paging or blocking on Rahdar&apos;s account, and a{' '}
            <strong>security setting</strong> restricting that subscription to Rahdar&apos;s own role. Production
            routing is untouched — the divert copies, it does not take.
          </>
        ),
        stays: (
          <>
            None of those objects disappears when the broker restarts. Removing this subscription is what removes them;
            nothing else will. The equivalent, for an estate that deploys from <Code>broker.xml</Code>, is a{' '}
            <Code>divert</Code> onto <Code>rahdar.capture.…</Code> with{' '}
            <Code>&lt;exclusive&gt;false&lt;/exclusive&gt;</Code>, plus an <Code>address-setting</Code> for{' '}
            <Code>rahdar.capture.&lt;instance&gt;.#</Code> with <Code>DROP</Code>, a <Code>ring-size</Code>, a{' '}
            <Code>max-size-bytes</Code> and an <Code>expiry-delay</Code>. The preview below shows the exact
            configuration.
          </>
        ),
      };
  }
}

/** One line of what a capture changes on the brokers, in the words of the system, for the summary above Details. */
const CHANGE_LINE: Record<CaptureSystem, string> = {
  artemis: 'Adds a divert and a capture subscription on every live node, and changes the routing configuration.',
  activemq: "Adds a consumer queue on the broker's mirror of each destination, on every live node.",
  rabbitmq: 'Adds a stream beside each queue and binds it wherever the queue is bound.',
};

/** A disclosure: a button that says what it opens, with aria-expanded, and the content kept out of sight until asked for. */
function Details({ label, children }: Readonly<{ label: string; children: ReactNode }>) {
  const [open, setOpen] = useState(false);
  return (
    <>
      <Button
        size="compact-xs"
        variant="subtle"
        color="var(--as-text-dimmed)"
        aria-expanded={open}
        onClick={() => setOpen((v) => !v)}
        rightSection={<IconChevronDown size={ICON.sm} aria-hidden className={open ? classes.open : undefined} />}
        style={{ alignSelf: 'flex-start' }}
      >
        {label}
      </Button>
      <Collapse expanded={open}>{children}</Collapse>
    </>
  );
}

/**
 * What this does, once: three lines the operator reads before agreeing (what is stored, who can search it, what
 * changes on the broker), then the full explanation, the rollback and the masking rules behind Details. This is the
 * last screen before Rahdar starts storing payload, so the summary is always on the form and never behind a link.
 */
function WhatThisDoes({
  system,
  pattern,
  retention,
  capture,
}: Readonly<{ system: CaptureSystem; pattern: string; retention: number; capture: boolean }>) {
  const target = pattern.trim() || 'these subscriptions';
  const words = captureWords(system, target);
  const days = `${retention} day${retention === 1 ? '' : 's'}`;
  return (
    <Notice tone="warning" title={capture ? words.title : 'This stores message bodies'}>
      <Stack gap="xs">
        <ul className={classes.summary}>
          <li>
            {capture
              ? `Stores every message ${target} routes (headers, properties and body) for ${days} or until the size bound, then deletes it.`
              : `Keeps a copy of what Rahdar sees on ${target} (headers, application properties and body) for ${days}, then deletes it.`}
          </li>
          <li>Searchable by anyone who can read messages on this cluster.</li>
          <li>
            {capture ? CHANGE_LINE[system] : 'Sampling records what was seen, not everything that passed through.'}
          </li>
        </ul>
        <Details label="Details">
          <Stack gap="sm" pt="xs">
            {capture ? <Text size="sm">{words.how}</Text> : null}
            <Text size="sm">
              {capture
                ? 'Capture records everything the destination routed, up to its bounds; anything past them is counted as missed, never silently dropped.'
                : 'Sampling polls and records what it saw; a message consumed between two polls is never recorded.'}{' '}
              Sensitive values are stored masked and credentials are never stored; the originals of other masked values
              are sealed, and only users with <code>message:clear</code> can see them.
            </Text>
            {capture ? <Text size="sm">{words.stays}</Text> : null}
          </Stack>
        </Details>
      </Stack>
    </Notice>
  );
}

/** The pattern field's words and the capture mode's one-line description, per system. */
const PATTERN_WORDS: Record<CaptureSystem, { description: string; placeholder: string; capture: string }> = {
  artemis: {
    description: 'Artemis wildcards: * is one level, # is many. ORDER.# captures every ORDER subscription.',
    placeholder: 'ORDER.IN',
    capture:
      "Rahdar installs a divert-fed tap on every live node and records everything the destination routed, whether or not anything consumed it. It changes the broker's routing configuration.",
  },
  activemq: {
    description: 'ActiveMQ wildcards: * is one segment, > is the rest. ORDER.> captures every ORDER queue.',
    placeholder: 'ORDER.IN',
    capture:
      "Rahdar adds a consumer queue on the broker's mirror of each destination, on every live node, and records everything sent to it, whether or not anything consumed it. The broker must run with useMirroredQueues.",
  },
  rabbitmq: {
    description:
      "RabbitMQ wildcards: * matches any characters, regex('…') a regular expression. A queue is vhost/name.",
    placeholder: '/orders',
    capture:
      "Rahdar adds a stream beside each queue and binds it wherever the queue is bound, then records everything the exchanges route to the queue, whether or not anything consumed it. It changes the cluster's topology.",
  },
};

/** The capture words of a system; an unknown system reads as Artemis, the one that was the screen's first. */
function captureSystemOf(system: string | undefined): CaptureSystem {
  return system === 'rabbitmq' || system === 'activemq' ? system : 'artemis';
}

/** A bound the server enforces, checked on blur with the same limits so a refusal is seen beside its field. */
interface Limit {
  label: string;
  description: string;
  min: number;
  max: number;
}

const LIMITS = {
  ringSize: {
    label: 'Ring size (messages per node)',
    description: 'How many copies each capture subscription holds before the broker drops the oldest.',
    min: 100,
    max: 1_000_000,
  },
  maxMegabytes: {
    label: 'Stored payload limit (MB)',
    description: "Payload this subscription may keep in Rahdar's database before it reports itself degraded.",
    min: 1,
    max: 1_000_000,
  },
  maxRate: {
    label: 'Rate limit (messages per second)',
    description: 'Capture slows to this rate; the capture subscription holds the backlog up to its bound.',
    min: 1,
    max: 1_000_000,
  },
  bodyCapKilobytes: {
    label: 'Body stored per message (KB)',
    description: 'A longer body is stored truncated, and marked so.',
    min: 1,
    max: 16 * 1024,
  },
} satisfies Record<string, Limit>;

type BoundField = keyof typeof LIMITS;

function rangeError(limit: Limit, value: number | string): string | null {
  if (value === '') return null;
  const n = Number(value);
  return n < limit.min || n > limit.max
    ? `Must be between ${limit.min.toLocaleString()} and ${limit.max.toLocaleString()}.`
    : null;
}

/** The optional bounds of a capture, behind a disclosure; defaults apply where they are left empty. */
function CaptureBounds({
  open,
  onToggle,
  bounds,
  errors,
  frozen,
  onChange,
  onBlur,
}: Readonly<{
  open: boolean;
  onToggle: () => void;
  bounds: Record<BoundField, number | string>;
  errors: Partial<Record<string, string | null>>;
  frozen: boolean;
  onChange: (field: BoundField, value: number | string) => void;
  onBlur: (field: BoundField) => void;
}>) {
  return (
    <>
      <Group gap="xs" wrap="nowrap">
        <Button
          size="compact-xs"
          variant="subtle"
          color="var(--as-text-dimmed)"
          aria-expanded={open}
          onClick={onToggle}
          rightSection={<IconChevronDown size={ICON.sm} aria-hidden className={open ? classes.open : undefined} />}
        >
          {open ? 'Hide capture bounds' : 'Capture bounds'}
        </Button>
        {open ? null : (
          <Text size="xs" c="dimmed">
            Defaults apply when left empty.
          </Text>
        )}
      </Group>
      <Collapse expanded={open}>
        <Stack gap="xs">
          {(Object.keys(LIMITS) as BoundField[]).map((field) => (
            <NumberInput
              key={field}
              label={LIMITS[field].label}
              description={LIMITS[field].description}
              min={LIMITS[field].min}
              max={LIMITS[field].max}
              value={bounds[field]}
              readOnly={frozen}
              error={errors[field]}
              onChange={(v) => onChange(field, v)}
              onBlur={() => onBlur(field)}
              size="xs"
            />
          ))}
        </Stack>
      </Collapse>
    </>
  );
}

/** What capture would do, from the server's dry run — the same objects it will create. */
function CapturePreview({ preview }: Readonly<{ preview: SqlCapturePreviewView }>) {
  if (preview.refusal) {
    return (
      <Notice tone="danger" title="Capture would be refused">
        {preview.refusal}
      </Notice>
    );
  }
  const destinations = (preview.destinations ?? []).map(nameOf);
  const nodes = preview.nodes ?? [];
  return (
    <Stack gap="xs" role="status" aria-live="polite">
      <Text size="sm">
        Covers {destinations.length} destination{destinations.length === 1 ? '' : 's'}: {destinations.join(', ')}
      </Text>
      <Text size="sm">
        Installed on {nodes.length} live node{nodes.length === 1 ? '' : 's'}: {nodes.join(', ')}
      </Text>
      <Details label="Objects and configuration">
        <Stack gap="sm" pt="xs">
          <Text size="sm">
            Each capture subscription holds at most {(preview.ringMessages ?? 0).toLocaleString()} messages or{' '}
            {bytes(preview.ringBytes ?? 0)}, whichever is reached first. Past that the broker drops the oldest copy and
            Rahdar reports it as missed.
          </Text>
          <Text size="xs" fw="strong">
            Created on every listed node
          </Text>
          <Stack gap="xxs">
            {(preview.brokerObjects ?? []).map((object) => (
              <Code key={object}>{object}</Code>
            ))}
          </Stack>
          {preview.brokerXml ? (
            <>
              <Text size="xs" fw="strong">
                The configuration this capture relies on
              </Text>
              <Code block tabIndex={0} role="region" aria-label="Configuration, scrollable" className={classes.config}>
                {preview.brokerXml}
              </Code>
            </>
          ) : null}
        </Stack>
      </Details>
    </Stack>
  );
}

const SAMPLE: ActionVerb = { verb: 'Start sampling', past: 'Started sampling', progressive: 'Starting sampling' };
const CAPTURE: ActionVerb = { verb: 'Start capturing', past: 'Started capturing', progressive: 'Starting capturing' };

const optional = (value: number | string, scale = 1) => (value === '' ? undefined : Number(value) * scale);

/** The request the form makes; the capture bounds are only sent for a capture. */
function subscriptionBody(form: {
  pattern: string;
  retention: number;
  intervalMs: number | string;
  mode: 'SAMPLE' | 'CAPTURE';
  filterString: string;
  bounds: Record<BoundField, number | string>;
}): SqlIndexSubscriptionRequest {
  const { pattern, retention, intervalMs, mode, filterString, bounds } = form;
  const base = {
    subscriptionPattern: pattern.trim(),
    retentionDays: retention,
    intervalMs: Number(intervalMs) || 5000,
    enabled: true,
    mode,
  };
  if (mode !== 'CAPTURE') return base;
  return {
    ...base,
    filterString: filterString.trim() || undefined,
    ringSize: optional(bounds.ringSize),
    maxBytes: optional(bounds.maxMegabytes, 1024 * 1024),
    maxRate: optional(bounds.maxRate),
    bodyCapBytes: optional(bounds.bodyCapKilobytes, 1024),
  };
}

/** Why the form cannot be submitted yet, in words; null when it can. */
function blockedReason(permitted: boolean, capture: boolean, pattern: string, invalid: boolean): string | null {
  if (!permitted) {
    return capture
      ? 'Turning capture on needs the capture write permission.'
      : 'Creating a subscription needs the settings write permission.';
  }
  if (pattern.trim().length === 0) return 'Enter a subscription or pattern first.';
  return invalid ? 'Correct the highlighted fields first.' : null;
}

/** Sampling starts at once; capture is previewed first, then armed by typing the pattern. */
function SubmitControls({
  capture,
  preview,
  body,
  blocked,
  canCapture,
  creating,
  previewing,
  onEdit,
  onStart,
  onPreview,
}: Readonly<{
  capture: boolean;
  preview: SqlCapturePreviewView | null;
  body: SqlIndexSubscriptionRequest;
  blocked: string | null;
  canCapture: boolean;
  creating: boolean;
  previewing: boolean;
  onEdit: () => void;
  onStart: () => void;
  onPreview: () => void;
}>) {
  if (capture && preview) {
    return (
      <Stack gap="xs">
        <CapturePreview preview={preview} />
        {preview.refusal ? null : (
          <HoldToConfirm
            label={`Start capturing ${body.subscriptionPattern ?? ''}`.trim()}
            loading={creating}
            disabled={!canCapture}
            onConfirm={onStart}
          />
        )}
        <Group>
          <Button size="compact-xs" variant="subtle" disabled={creating} onClick={onEdit}>
            Edit
          </Button>
        </Group>
      </Stack>
    );
  }
  return (
    <Group>
      <Button
        size="xs"
        disabled={blocked !== null}
        loading={capture ? previewing : creating}
        onClick={capture ? onPreview : onStart}
      >
        {capture ? 'Preview capture' : 'Start sampling'}
      </Button>
      {blocked ? (
        <Text size="xs" c="dimmed">
          {blocked}
        </Text>
      ) : null}
    </Group>
  );
}

/**
 * The form that starts storing message payload.
 *
 * <p>What will be kept, and for how long, is stated on the form itself rather than
 * in documentation. An operator cannot consent to storing bodies they were never
 * told were being stored, and this is the last screen before it starts.
 *
 * <p>Capture is armed from its dry run: the form freezes on what was previewed and
 * the pattern is typed to confirm, so what the operator agreed to is what is created.
 */
function CreateSubscription({
  clusterId,
  system,
  canWrite,
  canCapture,
}: Readonly<{
  clusterId: string;
  system: CaptureSystem;
  canWrite: boolean;
  canCapture: boolean;
}>) {
  const create = useCreateIndexSubscription(clusterId);
  const previewCapture = usePreviewIndexSubscription(clusterId);
  const [pattern, setPattern] = useState('');
  const [retentionDays, setRetentionDays] = useState<number | string>(7);
  const [intervalMs, setIntervalMs] = useState<number | string>(5000);
  const [mode, setMode] = useState<'SAMPLE' | 'CAPTURE'>('SAMPLE');
  const [filterString, setFilterString] = useState('');
  const [showBounds, setShowBounds] = useState(false);
  const [bounds, setBounds] = useState<Record<BoundField, number | string>>({
    ringSize: '',
    maxMegabytes: '',
    maxRate: '',
    bodyCapKilobytes: '',
  });
  const [errors, setErrors] = useState<Partial<Record<string, string | null>>>({});
  const [preview, setPreview] = useState<SqlCapturePreviewView | null>(null);

  const frozen = preview !== null;
  const capture = mode === 'CAPTURE';
  const retention = Number(retentionDays) || 7;
  const permitted = capture ? canCapture : canWrite;
  const invalid = Object.values(errors).some(Boolean);

  const check = (field: string, error: string | null) => setErrors((prev) => ({ ...prev, [field]: error }));

  const body = subscriptionBody({ pattern, retention, intervalMs, mode, filterString, bounds });

  const start = () =>
    create.mutate(body, {
      onSuccess: () => {
        notify.succeeded({
          action: capture ? CAPTURE : SAMPLE,
          subject: capture
            ? `${body.subscriptionPattern} — the tap is installed on the next pass`
            : `${body.subscriptionPattern}`,
        });
        setPattern('');
        setPreview(null);
      },
      onError: (error) => {
        if (!heldOf(error)) return;
        notify.settle(error, {
          action: capture ? CAPTURE : SAMPLE,
          subject: `${body.subscriptionPattern}`,
          cause: error.message,
          next: '',
          onHeld: () => {
            setPattern('');
            setPreview(null);
          },
        });
      },
    });

  const blocked = blockedReason(permitted, capture, pattern, invalid);

  return (
    <Stack gap="xs" className={classes.form}>
      <TextInput
        label="Subscription or pattern"
        description={PATTERN_WORDS[system].description}
        placeholder={PATTERN_WORDS[system].placeholder}
        value={pattern}
        readOnly={frozen}
        onChange={(e) => setPattern(e.currentTarget.value)}
        size="xs"
      />
      <SegmentedControl
        size="xs"
        value={mode}
        readOnly={frozen}
        onChange={(v) => setMode(v as 'SAMPLE' | 'CAPTURE')}
        data={[
          { value: 'SAMPLE', label: 'Sample' },
          { value: 'CAPTURE', label: 'Capture everything' },
        ]}
      />
      <Text size="xs" c="dimmed">
        {mode === 'SAMPLE'
          ? 'Just sampling: Rahdar polls these subscriptions and records what it saw. A message that arrives and is consumed between two polls is never recorded.'
          : PATTERN_WORDS[system].capture}
      </Text>
      {capture && system === 'artemis' ? (
        <TextInput
          label="Capture filter (optional)"
          description="An Artemis filter expression. Narrows both what the broker copies and what Rahdar stores."
          placeholder="tenant = 'acme'"
          value={filterString}
          readOnly={frozen}
          onChange={(e) => setFilterString(e.currentTarget.value)}
          size="xs"
        />
      ) : null}
      <Group grow>
        <NumberInput
          label="Keep for (days)"
          min={1}
          max={90}
          value={retentionDays}
          readOnly={frozen}
          error={errors.retentionDays}
          onChange={setRetentionDays}
          onBlur={() =>
            check('retentionDays', rangeError({ label: '', description: '', min: 1, max: 90 }, retentionDays))
          }
          size="xs"
        />
        <NumberInput
          label="Read every (ms)"
          min={1000}
          max={3_600_000}
          step={1000}
          value={intervalMs}
          readOnly={frozen}
          error={errors.intervalMs}
          onChange={setIntervalMs}
          onBlur={() =>
            check('intervalMs', rangeError({ label: '', description: '', min: 1000, max: 3_600_000 }, intervalMs))
          }
          size="xs"
        />
      </Group>
      {capture ? (
        <>
          <CaptureBounds
            open={showBounds}
            onToggle={() => setShowBounds((open) => !open)}
            bounds={bounds}
            errors={errors}
            frozen={frozen}
            onChange={(field, v) => setBounds((prev) => ({ ...prev, [field]: v }))}
            onBlur={(field) => check(field, rangeError(LIMITS[field], bounds[field]))}
          />
        </>
      ) : null}
      <WhatThisDoes system={system} pattern={pattern} retention={retention} capture={capture} />

      {create.isError && !heldOf(create.error) ? <ErrorState variant="inline" error={create.error} /> : null}
      {previewCapture.isError ? <ErrorState variant="inline" error={previewCapture.error} /> : null}

      <SubmitControls
        capture={capture}
        preview={preview}
        body={body}
        blocked={blocked}
        canCapture={canCapture}
        creating={create.isPending}
        previewing={previewCapture.isPending}
        onEdit={() => setPreview(null)}
        onStart={start}
        onPreview={() => previewCapture.mutate(body, { onSuccess: setPreview })}
      />
    </Stack>
  );
}

/**
 * Index subscriptions for this cluster (ADR-0059). The index is opt-in, per subscription,
 * retention-bounded and disposable, and this screen is where all four of those are
 * true or not.
 */
export function IndexSubscriptions() {
  const { clusterId } = useParams({ strict: false }) as { clusterId: string };
  const subscriptions = useIndexSubscriptions(clusterId);
  const clusters = useClusters();
  const system = captureSystemOf(clusters.data?.find((c) => c.id === clusterId)?.system.id);
  const { can, loading } = useCan();
  // While grants are still loading the control is offered: refusing before the
  // answer has arrived is a claim that was never checked.
  const canWrite = loading || can('settings:write', clusterId);
  // Capture mutates broker routing, so it is a different authority from changing how
  // often Rahdar polls. Offered while grants are still loading, like everything else.
  const canCapture = loading || can('capture:write', clusterId);
  const columns = useMemo(
    () => subscriptionColumns({ clusterId, canWrite, canCapture }),
    [clusterId, canWrite, canCapture],
  );

  if (subscriptions.isError) {
    return <ErrorState error={subscriptions.error} onRetry={() => void subscriptions.refetch()} />;
  }
  if (subscriptions.isPending) {
    return <LoadingState label="Loading index subscriptions" blockSize="8rem" />;
  }

  return (
    <Stack gap="lg">
      <Section title="Subscriptions" headingLevel={3}>
        <DataTable
          variant="static"
          label="Index subscriptions"
          storageKey="sql.index"
          columns={columns}
          data={subscriptions.data}
          rowKey={(subscription) => subscription.id ?? ''}
          empty={
            <EmptyState
              kind="empty"
              title="Nothing is being indexed"
              description="No subscription on this cluster is captured, so Message search answers every query from the live brokers and cannot find a message that has already been consumed. Index a subscription below to change that — it stores message payload, so it is a deliberate choice rather than a default."
            />
          }
        />
      </Section>

      <Section title="Index a subscription" headingLevel={3}>
        <CreateSubscription clusterId={clusterId} system={system} canWrite={canWrite} canCapture={canCapture} />
      </Section>
    </Stack>
  );
}
