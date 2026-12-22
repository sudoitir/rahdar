import { useState } from 'react';
import { featureGate } from '../../kernel/auth/featureGate.ts';
import { FEATURE } from '../../kernel/clusterFeatureIds.ts';
import { featureStatus } from '../../kernel/shell/useClusterFeature.ts';
import type { GateVerdict } from '../../ui/permissionGate.ts';
import { Button, Checkbox, Group, Modal, Select, Stack, Switch, Text } from '@mantine/core';
import { useDebouncedValue } from '@mantine/hooks';
import { useForm, type UseFormReturnType } from '@mantine/form';
import { useNavigate } from '@tanstack/react-router';

import { useCan } from '../../kernel/auth/useCan.ts';
import { nameOf } from '../../kernel/api/resourceId.ts';
import { useCluster, useClusters } from '../clusters/index.ts';
import { useDestinationOptions } from '../resources/index.ts';
import { DescriptionList } from '../../ui/DescriptionList.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { focusFirstInvalid } from '../../ui/formErrors.ts';
import { heldOf } from '../../ui/held.ts';
import { HeldRequestLink } from '../../ui/HeldRequestLink.tsx';
import { HoldToConfirm } from '../../ui/HoldToConfirm.tsx';
import { LoadingState } from '../../ui/LoadingState.tsx';
import { Notice } from '../../ui/Notice.tsx';
import { notify } from '../../ui/notify.ts';
import { Section } from '../../ui/Section.tsx';
import { StatusBadge } from '../../ui/StatusBadge.tsx';
import {
  useLogTransferExecute,
  useLogTransferPreview,
  type Finding,
  type LogPurpose,
  type LogSelection,
  type LogTransferRunView,
} from './api.ts';
import { bytes, plural, PURPOSE, RESOLUTION_BASIS, type Resolution } from './words.ts';
import { formatNumber } from '../../ui/number.ts';

/** A selection by id takes at most this many records; a range has no such limit. */
const MAX_RECORD_IDS = 1000;

/** How many topics the picker offers at once; the operator narrows by typing. */
const TOPIC_LIMIT = 50;

const START = { verb: 'Start', past: 'Started', progressive: 'Starting' } as const;

const GROUPS: { kind: Finding['kind']; title: string }[] = [
  { kind: 'REFUSE', title: 'Refused' },
  { kind: 'WARN', title: 'Needs your acknowledgement' },
  { kind: 'UNKNOWN', title: 'Could not be checked, so not counted as passing' },
];

/** What the copy reads, as a sentence without its full stop. A re-drive reads its own topic, which the title names. */
function selectionWords(selection: LogSelection, topicName: string, purpose: LogPurpose): string {
  if (selection.ids) return `From the ${plural(selection.ids.length, 'selected record')} of ${topicName}`;
  const range = selection.range;
  const where = range?.partition == null ? '' : ` on partition ${range.partition}`;
  const from = range?.fromOffset == null ? '' : ` from offset ${formatNumber(range.fromOffset)}`;
  const until = range?.untilOffset == null ? '' : ` up to offset ${formatNumber(range.untilOffset)}`;
  const times = range?.fromTime || range?.untilTime ? ' within the chosen time range' : '';
  const filter = selection.filter ? ` matching ${selection.filter}` : '';
  const what = purpose === 'REDRIVE' ? 'Only records not yet re-driven' : `From every record of ${topicName}`;
  return `${what}${where}${from}${until}${times}${filter}`;
}

/** What the run would do, as one sentence an operator can check before arming it. */
function blastRadius(run: LogTransferRunView, clusterName: (id: string) => string): string {
  const what =
    run.estimate == null
      ? 'the selected records (how many is not known until the run counts them)'
      : `${plural(run.estimate, 'record')} (${bytes(run.estimateBytes)})`;
  const source = nameOf(run.source.topic ?? '');
  const unchanged = `${source} is unchanged; nothing is removed.`;
  if (!run.target.topic) {
    return `${PURPOSE[run.purpose]} ${what} from ${source} back to the topics they came from, on ${clusterName(run.target.clusterId)}. ${unchanged}`;
  }
  return `${PURPOSE[run.purpose]} ${what} from ${source} on ${clusterName(run.source.clusterId)} to ${nameOf(run.target.topic)} on ${clusterName(run.target.clusterId)}. ${unchanged}`;
}

/** The action the confirm control names: the verb and how many records it covers. */
function confirmWords(run: LogTransferRunView): string {
  return `${PURPOSE[run.purpose]} ${run.estimate == null ? 'records' : plural(run.estimate, 'record')}`;
}

interface Destination {
  targetClusterId: string;
  targetTopic: string;
  keepPartitions: boolean;
}

/** The selection step: where the records go. A re-drive goes back to each record's own origin, so nothing is asked. */
function DestinationForm({
  clusterId,
  purpose,
  sourceSystem,
  form,
  blockedReason,
  previewing,
  onCancel,
  onSubmit,
}: Readonly<{
  clusterId: string;
  purpose: LogPurpose;
  sourceSystem: string | undefined;
  form: UseFormReturnType<Destination>;
  blockedReason: string | null;
  previewing: boolean;
  onCancel: () => void;
  onSubmit: () => void;
}>) {
  const clusters = useClusters();
  const { canAnywhere, loading } = useCan();
  const [search, setSearch] = useState('');
  const [debounced] = useDebouncedValue(search, 200);
  const { targetClusterId } = form.values;
  const topics = useDestinationOptions(targetClusterId, { q: debounced || undefined, size: TOPIC_LIMIT }, true);

  const clusterOptions = (clusters.data ?? []).map((c) => {
    const sameSystem = sourceSystem === undefined || c.system?.id === sourceSystem;
    const mayProduce = loading || canAnywhere('message:produce', c.id);
    let reason = '';
    if (!sameSystem) reason = ': a copy stays within one system';
    else if (!mayProduce) reason = ': you do not have the "Produce messages" permission here';
    return { value: c.id, label: `${c.name}${reason}`, disabled: reason !== '' };
  });
  const topicOptions = (topics.data?.data ?? [])
    .filter((t, i, all) => all.findIndex((o) => o.id === t.id) === i)
    .map((t) => ({
      value: t.id,
      label: t.allowedActions.includes('message:produce') ? t.name : `${t.name}: you may not produce to it`,
      disabled: !t.allowedActions.includes('message:produce'),
    }));

  return (
    <form
      noValidate
      onSubmit={(e) => {
        e.preventDefault();
        onSubmit();
      }}
    >
      <Stack gap="sm">
        {purpose === 'REDRIVE' ? (
          <Text size="sm">
            Each record goes back to the topic it came from, on this cluster: the one its origin header names, else the
            single origin you mapped, else, once you acknowledge it, the one the topic's name gives.
          </Text>
        ) : (
          <>
            <Select
              label="Target cluster"
              data={clusterOptions}
              allowDeselect={false}
              searchable
              value={targetClusterId}
              onChange={(value) => {
                if (value) {
                  form.setFieldValue('targetClusterId', value);
                  form.setFieldValue('targetTopic', '');
                  setSearch('');
                }
              }}
              {...(targetClusterId === clusterId ? { description: 'This cluster' } : {})}
              error={clusters.isError ? 'Rahdar could not list the clusters.' : undefined}
            />
            <Select
              label="Target topic"
              description="The topic must already exist. Rahdar never creates it."
              data={topicOptions}
              searchable
              clearable
              nothingFoundMessage={topics.isPending ? 'Looking for topics…' : 'No topic matches'}
              searchValue={search}
              onSearchChange={setSearch}
              filter={({ options }) => options}
              {...form.getInputProps('targetTopic')}
              onChange={(value) => form.setFieldValue('targetTopic', value ?? '')}
              required
            />
          </>
        )}
        {/* A re-drive writes to the origin topics, which may have another partition count than the dead-letter topic:
            the operator needs this switch there too, or such a re-drive is refused with no way to say otherwise. */}
        <Switch
          label="Keep partitions when both topics have the same number"
          description="Otherwise each record goes to the partition its key chooses. Records without a key are spread."
          checked={form.values.keepPartitions}
          onChange={(e) => form.setFieldValue('keepPartitions', e.currentTarget.checked)}
        />
        {blockedReason ? <Text size="sm">{blockedReason}</Text> : null}
        <Group gap="sm" justify="flex-end">
          <Button size="xs" variant="default" onClick={onCancel}>
            Cancel
          </Button>
          <Button type="submit" size="xs" loading={previewing}>
            Preview
          </Button>
        </Group>
      </Stack>
    </form>
  );
}

/** What the preview found, what must be acknowledged, and the control that arms the run. */
function PreviewPanel({
  run,
  acked,
  onAck,
  execute,
  clusterName,
  onStart,
  onPreviewAgain,
  onChangeDestination,
  purpose,
}: Readonly<{
  run: LogTransferRunView;
  acked: ReadonlySet<string>;
  onAck: (code: string, on: boolean) => void;
  execute: ReturnType<typeof useLogTransferExecute>;
  clusterName: (id: string) => string;
  onStart: () => void;
  onPreviewAgain: () => void;
  onChangeDestination: () => void;
  purpose: LogPurpose;
}>) {
  const refused = run.findings.some((f) => f.kind === 'REFUSE');
  const warnings = run.findings.filter((f) => f.kind === 'WARN');
  const unacked = warnings.filter((f) => !acked.has(f.code)).length;
  const held = heldOf(execute.error);

  return (
    <Stack gap="md">
      <Stack gap="xs" aria-live="polite">
        <Text size="sm" fw="strong">
          {blastRadius(run, clusterName)}
        </Text>
        <Text size="sm">
          {refused
            ? 'The target cannot accept this copy. The reasons are below; nothing will run.'
            : 'The target can accept it.'}
        </Text>
      </Stack>

      <DescriptionList
        label="What this copy does"
        items={[
          ...run.targets.map((t) => {
            const basis: Resolution = t.resolution ?? 'MAPPING';
            const guessed = basis === 'NAME';
            return {
              // One topic can take records on two bases, so the basis is part of the term, which tells the rows apart.
              term:
                purpose === 'REDRIVE' ? `To ${nameOf(t.topic)} · ${RESOLUTION_BASIS[basis]}` : `To ${nameOf(t.topic)}`,
              value: guessed ? (
                <Group gap="sm" component="span">
                  {plural(t.count, 'record')}
                  <StatusBadge tone="warning">Guessed from the name</StatusBadge>
                </Group>
              ) : (
                plural(t.count, 'record')
              ),
              hint: guessed ? 'Sent only once you acknowledge the warning below' : undefined,
            };
          }),
          ...(run.unresolved > 0
            ? [
                {
                  term: 'Not sent',
                  value: plural(run.unresolved, 'record'),
                  hint: 'Their origin topic could not be resolved, so they stay where they are',
                },
              ]
            : []),
          { term: 'Partitions', value: run.partitionRuleWords },
        ]}
      />

      {GROUPS.map((group) => {
        const rows = run.findings.filter((f) => f.kind === group.kind);
        if (rows.length === 0) return null;
        return (
          <Section key={group.kind} title={group.title} headingLevel={3}>
            {rows.map((f) =>
              f.kind === 'WARN' ? (
                <Checkbox
                  key={f.code}
                  label={f.words}
                  checked={acked.has(f.code)}
                  onChange={(e) => onAck(f.code, e.currentTarget.checked)}
                />
              ) : (
                <Text key={f.code} size="sm">
                  {f.words}
                </Text>
              ),
            )}
          </Section>
        );
      })}

      {run.stale ? (
        <Notice
          tone="warning"
          title="This preview is out of date"
          action={
            <Button size="xs" variant="default" onClick={onPreviewAgain}>
              Preview again
            </Button>
          }
        >
          The topic or the target changed since it was taken. Nothing was copied.
        </Notice>
      ) : null}

      {held ? (
        <Notice tone="info" title="Sent for approval" action={<HeldRequestLink id={held.id} />}>
          {held.summary} is held until it is approved. Nothing has been copied yet.
        </Notice>
      ) : null}

      {execute.isError && !held ? (
        <ErrorState
          error={execute.error}
          next="Nothing was copied. Preview again to confirm the copy as it is now."
          actions={
            <Button size="xs" variant="default" onClick={onPreviewAgain}>
              Preview again
            </Button>
          }
        />
      ) : null}

      {refused || run.stale || held ? null : (
        <Stack gap="xs">
          {unacked > 0 ? (
            <Text size="sm">
              Acknowledge {unacked === 1 ? 'the warning' : `the ${unacked} warnings`} above to run this.
            </Text>
          ) : null}
          <HoldToConfirm
            label={confirmWords(run)}
            loading={execute.isPending}
            disabled={unacked > 0 || execute.isPending}
            onConfirm={onStart}
          />
        </Stack>
      )}

      <Group gap="sm">
        <Button size="xs" variant="default" onClick={onChangeDestination}>
          {purpose === 'REDRIVE' ? 'Back' : 'Change the destination'}
        </Button>
      </Group>
    </Stack>
  );
}

/** The acknowledged codes with one added or removed. */
function withAck(acked: ReadonlySet<string>, code: string, on: boolean): Set<string> {
  const next = new Set(acked);
  if (on) next.add(code);
  else next.delete(code);
  return next;
}

/**
 * Destination, preview and confirm for one copy of a log's records, or a re-drive of a dead-letter topic
 * (ADR-0243). Nothing touches a broker until the frozen plan is confirmed: the preview states the blast radius,
 * the partition rule and every finding, a warning is acknowledged one by one, and the run is armed by pressing and
 * holding a button that names how many records it copies. A held run (the approval gate) says so and links to its
 * request. Once the run is accepted the operator is taken to it.
 */
export function LogCopyDialog({
  clusterId,
  topicId,
  purpose,
  selection,
  opened,
  onClose,
  onStarted,
}: Readonly<{
  clusterId: string;
  /** The source topic's canonical id. */
  topicId: string;
  purpose: LogPurpose;
  selection: LogSelection;
  opened: boolean;
  onClose: () => void;
  onStarted?: () => void;
}>) {
  const navigate = useNavigate();
  const { canAnywhere, loading } = useCan();
  const clusters = useClusters();
  const source = useCluster(clusterId);
  const preview = useLogTransferPreview(clusterId);
  const execute = useLogTransferExecute(clusterId);
  const [acked, setAcked] = useState<Set<string>>(new Set());
  const topicName = nameOf(topicId);

  const form = useForm<Destination>({
    initialValues: { targetClusterId: clusterId, targetTopic: '', keepPartitions: true },
    validateInputOnBlur: true,
    validate: {
      targetTopic: (v) => (purpose === 'REDRIVE' || v.trim() ? null : 'Choose the topic the records go to.'),
    },
  });

  const close = () => {
    preview.reset();
    execute.reset();
    form.reset();
    setAcked(new Set());
    onClose();
  };

  const sourceGate: GateVerdict = featureGate(
    featureStatus(source.data?.features, FEATURE.messagesBrowse, clusterId),
    canAnywhere('message:read', clusterId),
    'Browse messages',
    { loading },
  ) ?? { kind: 'blocked', reason: 'This cluster cannot read these messages.' };
  const tooMany = selection.ids != null && selection.ids.length > MAX_RECORD_IDS;
  let blockedReason: string | null = null;
  if (sourceGate.kind === 'blocked') blockedReason = sourceGate.reason;
  else if (selection.filter) {
    blockedReason =
      'Copying the records that match a filter is not offered yet. Select the records, or copy a range of the topic.';
  } else if (tooMany) {
    blockedReason = `A selection by record takes at most ${formatNumber(MAX_RECORD_IDS)} records. Copy a range of the topic instead.`;
  }

  // While the list loads an id is not yet known to be foreign, so it does not read as another cluster.
  const clusterName = (id: string) =>
    clusters.data?.find((c) => c.id === id)?.name ?? (clusters.isPending ? 'the cluster' : 'another cluster');

  const takePreview = form.onSubmit((values) => {
    if (blockedReason) return;
    execute.reset();
    setAcked(new Set());
    preview.mutate({
      purpose,
      mode: 'COPY',
      source: topicId,
      selection,
      targetClusterId: purpose === 'REDRIVE' ? clusterId : values.targetClusterId,
      targetTopic: purpose === 'REDRIVE' ? null : values.targetTopic,
      keepPartitions: values.keepPartitions,
    });
  }, focusFirstInvalid(form.getInputNode));

  const data = preview.data;
  const start = () => {
    if (!data) return;
    execute.mutate(
      { runId: data.id, body: { planHash: data.planHash, override: false, acknowledged: [...acked] } },
      {
        onSuccess: (run) => {
          close();
          notify.succeeded({
            action: START,
            subject: `the ${PURPOSE[run.purpose].toLowerCase()} of ${run.estimate == null ? 'the selected records' : plural(run.estimate, 'record')}`,
          });
          void navigate({ to: `/clusters/${clusterId}/transfers/${run.id}` });
          onStarted?.();
        },
      },
    );
  };

  const title =
    purpose === 'REDRIVE' ? `Re-drive records from ${topicName}` : `Copy records from ${topicName} to a topic`;

  return (
    <Modal opened={opened} onClose={close} title={title} size="xl">
      <Stack gap="md">
        <Text size="sm">{selectionWords(selection, topicName, purpose)}.</Text>

        {data ? null : (
          <DestinationForm
            clusterId={clusterId}
            purpose={purpose}
            sourceSystem={source.data?.system.id}
            form={form}
            blockedReason={blockedReason}
            previewing={preview.isPending}
            onCancel={close}
            onSubmit={() => takePreview()}
          />
        )}

        {/* The live region and the panel share one slot of the stack: an empty region would otherwise open a gap. */}
        <div>
          <div aria-live="polite">
            {preview.isPending ? (
              <LoadingState label="Reading the topic and checking the target" blockSize="6rem" />
            ) : null}
            {preview.isError ? (
              <ErrorState
                error={preview.error}
                next={
                  purpose === 'REDRIVE'
                    ? 'Nothing was re-driven. Preview again.'
                    : 'Nothing was copied. Change the destination, or preview again.'
                }
              />
            ) : null}
          </div>

          {data ? (
            <PreviewPanel
              run={data}
              acked={acked}
              onAck={(code, on) => setAcked((prev) => withAck(prev, code, on))}
              execute={execute}
              clusterName={clusterName}
              onStart={start}
              onPreviewAgain={() => takePreview()}
              purpose={purpose}
              onChangeDestination={() => {
                preview.reset();
                execute.reset();
              }}
            />
          ) : null}
        </div>
      </Stack>
    </Modal>
  );
}
