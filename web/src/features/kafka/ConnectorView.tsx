import { useState } from 'react';
import { Button, Collapse, Group, Stack, Text } from '@mantine/core';
import { Link, useNavigate, useParams } from '@tanstack/react-router';

import { featureGate } from '../../kernel/auth/featureGate.ts';
import { useCan } from '../../kernel/auth/useCan.ts';
import { FEATURE } from '../../kernel/clusterFeatureIds.ts';
import { useClusterFeature } from '../../kernel/shell/useClusterFeature.ts';
import { DescriptionList } from '../../ui/DescriptionList.tsx';
import { EmptyState } from '../../ui/EmptyState.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import linkClasses from '../../ui/InlineLink.module.css';
import { LoadingState } from '../../ui/LoadingState.tsx';
import { HeldRequestLink } from '../../ui/HeldRequestLink.tsx';
import { Notice } from '../../ui/Notice.tsx';
import { Page } from '../../ui/Page.tsx';
import { PageHeader } from '../../ui/PageHeader.tsx';
import { PermissionGate } from '../../ui/PermissionGate.tsx';
import { Section } from '../../ui/Section.tsx';
import { DataTable, type Column } from '../../ui/table/index.ts';
import { ConnectConfigDialog } from './ConnectConfigDialog.tsx';
import { ConnectReview, verbOf } from './ConnectReview.tsx';
import { TASK_COLUMNS } from './connectColumns.tsx';
import { StateBadge } from './StateBadge.tsx';
import { errorWords, stateKey, stateWord, tasksWords } from './connectWords.ts';
import { useConnector, type ConnectorDetail, type ConnectorOp, type ConnectorSetting } from './connectApi.ts';

const SETTING_COLUMNS: Column<ConnectorSetting>[] = [
  { id: 'key', header: 'Setting', accessor: (s) => s.key, kind: 'status', priority: 'essential', wrap: 'separators' },
  {
    id: 'value',
    header: 'Value',
    accessor: (s) => {
      if (s.masked) return 'Hidden (set)';
      return s.reference ? `${s.value ?? ''} (reference)` : (s.value ?? '');
    },
    kind: 'text',
    priority: 'essential',
    wrap: 'separators',
  },
];

/**
 * What the connector, as the page now has it, still lacks of what the last action asked: a failed task after a restart or
 * resume, a connector not paused after a pause. Null when it is as asked, so the notice goes away on its own.
 */
function unsettledAfter(
  op: ConnectorOp,
  c: ConnectorDetail,
): { tone: 'warning' | 'danger'; title: string; lines: string[] } | null {
  if (op.kind !== 'control') return null;
  if (op.action === 'pause') {
    return stateKey(c.state) === 'PAUSED'
      ? null
      : { tone: 'danger', title: `Could not pause ${c.name}: it is ${stateWord(c.state).toLowerCase()}`, lines: [] };
  }
  if (op.action !== 'restart' && op.action !== 'resume') return null;
  const failed = c.tasks.filter((t) => stateKey(t.state) === 'FAILED');
  if (failed.length === 0 && stateKey(c.state) !== 'FAILED') return null;
  const running = c.tasks.filter((t) => stateKey(t.state) === 'RUNNING').length;
  const noun = c.tasks.length === 1 ? 'task' : 'tasks';
  // Nothing back is a failure, not a part of a success.
  const title =
    running === 0
      ? `Could not ${verbOf(op).verb.toLowerCase()} ${c.name}: ${failed.length === 1 ? 'its task is' : 'its tasks are'} still failed`
      : `${verbOf(op).past} ${running} of ${c.tasks.length} ${noun}`;
  return {
    tone: running === 0 ? 'danger' : 'warning',
    title,
    lines: failed.map((t) => `Task ${t.id}: ${t.trace ? errorWords(t.trace) : 'Failed'}`),
  };
}

/** The topics the connector reports; when it reports none, the ones its settings name, said to be from there. */
function topicsOf(c: { topics: string[]; config: { key: string; value?: string | null }[] }): {
  text: string;
  hint?: string;
} {
  if (c.topics.length > 0) return { text: c.topics.join(', ') };
  const named = c.config.find((s) => s.key === 'topics' || s.key === 'topics.regex')?.value;
  if (named) return { text: named, hint: 'From the connector settings; the worker reports none yet.' };
  return { text: 'None reported' };
}

/**
 * A trace, behind a disclosure: the error is already in words above, and the trace is for the one who digs. Opened, it is a
 * block that scrolls once it is long and takes a tab stop so a keyboard can scroll it.
 */
function Trace({ label, text, truncated }: Readonly<{ label: string; text: string; truncated?: boolean }>) {
  const [open, setOpen] = useState(false);
  return (
    <Stack gap="xxs">
      <Button
        size="compact-sm"
        variant="subtle"
        style={{ alignSelf: 'flex-start' }}
        aria-expanded={open}
        onClick={() => setOpen((o) => !o)}
      >
        {open ? 'Hide' : 'Show'} {label.charAt(0).toLowerCase()}
        {label.slice(1)}
      </Button>
      <Collapse expanded={open}>
        <Text
          component="pre"
          size="xs"
          ff="monospace"
          tabIndex={0}
          aria-label={label}
          mah="16rem"
          style={{ whiteSpace: 'pre-wrap', overflow: 'auto', margin: 0 }}
        >
          {text}
        </Text>
        {truncated ? (
          <Text size="xs" c="dimmed">
            The trace is cut: the worker reported more than is kept here.
          </Text>
        ) : null}
      </Collapse>
    </Stack>
  );
}

/**
 * One connector: its state, the error in words with the trace, its tasks, its settings with secrets hidden, and the
 * topics it reads or writes. Every action (edit settings, pause, resume, restart, delete) is reviewed first and
 * applied by holding; the ones the connector's state makes pointless are not offered.
 */
export function ConnectorView() {
  const { clusterId, connector: name } = useParams({ strict: false }) as { clusterId: string; connector: string };
  const navigate = useNavigate();
  const detail = useConnector(clusterId, name);
  const { can, loading } = useCan();
  const manage = useClusterFeature(clusterId, FEATURE.kafkaConnectorsManage);
  const gate = featureGate(manage, can('connector:write', clusterId), 'Change Kafka Connect connectors', { loading });
  const [editing, setEditing] = useState(false);
  const [op, setOp] = useState<ConnectorOp | null>(null);
  // The action that last ran: whether it left the connector as asked is read from the connector as the page now has it
  // (the apply refetches it), never from the apply's own answer, so the notice cannot disagree with the page.
  const [lastOp, setLastOp] = useState<ConnectorOp | null>(null);
  // The id of a change held for approval: the actions wait for it rather than invite a second submit.
  const [waiting, setWaiting] = useState<string | null>(null);
  const current = detail.data;
  const unsettled = lastOp && current ? unsettledAfter(lastOp, current) : null;
  const control = (action: 'pause' | 'resume' | 'restart' | 'delete', extra: { onlyFailed?: boolean } = {}) =>
    setOp({ kind: 'control', name, action, includeTasks: true, ...extra });

  const actions =
    current && gate ? (
      <PermissionGate verdict={gate} what={`changing ${name}`}>
        <Group gap="xs">
          <Button
            size="xs"
            variant="default"
            disabled={gate.kind === 'blocked' || waiting !== null}
            onClick={() => setEditing(true)}
          >
            Edit settings
          </Button>
          {stateKey(current.state) === 'PAUSED' ? (
            <Button
              size="xs"
              variant="default"
              disabled={gate.kind === 'blocked' || waiting !== null}
              onClick={() => control('resume')}
            >
              Resume
            </Button>
          ) : (
            <Button
              size="xs"
              variant="default"
              disabled={gate.kind === 'blocked' || waiting !== null}
              onClick={() => control('pause')}
            >
              Pause
            </Button>
          )}
          <Button
            size="xs"
            variant="default"
            disabled={gate.kind === 'blocked' || waiting !== null}
            onClick={() => control('restart')}
          >
            Restart
          </Button>
          {current.tasksFailed > 0 ? (
            <Button
              size="xs"
              variant="filled"
              disabled={gate.kind === 'blocked' || waiting !== null}
              onClick={() => control('restart', { onlyFailed: true })}
            >
              Restart failed tasks
            </Button>
          ) : null}
          <Button
            size="xs"
            variant="default"
            ms="lg"
            disabled={gate.kind === 'blocked' || waiting !== null}
            onClick={() => control('delete')}
          >
            Delete
          </Button>
        </Group>
      </PermissionGate>
    ) : null;

  let body;
  if (detail.isPending) body = <LoadingState label="Loading the connector" blockSize="12rem" />;
  else if (detail.isError) {
    // In a box of its own height, so the failure does not stretch over the page.
    body = (
      <div>
        <ErrorState error={detail.error} onRetry={() => void detail.refetch()} />
      </div>
    );
  } else {
    const c = detail.data;
    body = (
      <Stack gap="lg">
        {c.error ? (
          <Notice
            tone="danger"
            title={stateKey(c.state) === 'FAILED' ? `${name} has failed` : `${name} has a failed task`}
          >
            {errorWords(c.error)}
          </Notice>
        ) : null}
        <DescriptionList
          label="Connector"
          items={[
            { term: 'State', value: <StateBadge state={c.state} tasksFailed={c.tasksFailed} /> },
            { term: 'Type', value: c.type.toLowerCase() },
            { term: 'Class', value: c.plugin },
            { term: 'Worker', value: c.worker ?? 'Not assigned' },
            { term: 'Tasks', value: tasksWords(c) },
            {
              term: 'Topics',
              value: topicsOf(c).text,
              hint: topicsOf(c).hint ?? c.topicsNote ?? undefined,
            },
          ]}
        />
        {c.trace ? <Trace label="Trace of the connector" text={c.trace} truncated={c.traceTruncated} /> : null}
        <Section title="Tasks">
          <DataTable
            variant="static"
            columnsMenu={false}
            label="Tasks"
            storageKey="kafka.connect.tasks"
            columns={TASK_COLUMNS}
            data={c.tasks}
            rowKey={(t) => String(t.id)}
            height={{ maxRows: 12 }}
            empty={<EmptyState kind="empty" title="No tasks" description="The connector has no tasks assigned yet." />}
          />
          {c.tasks
            .filter((t) => t.trace)
            .map((t) => (
              <Trace key={t.id} label={`Trace of task ${t.id}`} text={t.trace ?? ''} />
            ))}
        </Section>
        <Section
          title="Settings"
          description="Secrets are never shown. A reference to a secret store is shown as written."
        >
          <DataTable
            variant="static"
            columnsMenu={false}
            label="Settings"
            storageKey="kafka.connect.settings"
            columns={SETTING_COLUMNS}
            data={c.config}
            rowKey={(s) => s.key}
            height={{ maxRows: 16 }}
            empty={null}
          />
        </Section>
      </Stack>
    );
  }

  return (
    <Page fill>
      <PageHeader
        title={name}
        meta={
          <Link to={`/clusters/${clusterId}/kafka/connect`} className={linkClasses.link}>
            All connectors
          </Link>
        }
        actions={actions}
      />
      {unsettled && lastOp ? (
        <Notice tone={unsettled.tone} title={unsettled.title}>
          <Stack gap="xxs">
            {unsettled.lines.map((line) => (
              <Text key={line} size="sm">
                {line}
              </Text>
            ))}
          </Stack>
        </Notice>
      ) : null}
      {waiting ? (
        <Notice tone="info" title="Waiting for approval" action={<HeldRequestLink id={waiting} />}>
          A change to this connector waits for a second person, so its actions are off until it is decided.
        </Notice>
      ) : null}
      {body}
      <ConnectConfigDialog
        clusterId={clusterId}
        connector={current ?? null}
        opened={editing && current !== undefined}
        onClose={() => setEditing(false)}
        onReview={(next) => {
          setEditing(false);
          setOp(next);
        }}
      />
      <ConnectReview
        clusterId={clusterId}
        op={op}
        onClose={() => setOp(null)}
        onHeld={(id) => setWaiting(id)}
        onApplied={(done) => {
          setLastOp(done);
          if (done.kind === 'control' && done.action === 'delete') {
            void navigate({ to: `/clusters/${clusterId}/kafka/connect` });
          }
        }}
      />
    </Page>
  );
}
