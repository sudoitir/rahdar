import { useState } from 'react';
import { Button, Group, List, Select, Stack, Text } from '@mantine/core';
import { useNavigate } from '@tanstack/react-router';

import { unreadable } from '../../../kernel/api/unreadable.ts';
import { useCan } from '../../../kernel/auth/useCan.ts';
import { SectionNav } from '../../../kernel/shell/SectionNav.tsx';
import { useTitlePart } from '../../../kernel/shell/pageTitle.ts';
import { CLUSTER_SETTINGS_GROUPS } from '../../../kernel/slots.ts';
import { ConfirmDialog } from '../../../ui/ConfirmDialog.tsx';
import { DescriptionList, type DescriptionItem } from '../../../ui/DescriptionList.tsx';
import { ErrorState } from '../../../ui/ErrorState.tsx';
import { LoadingState } from '../../../ui/LoadingState.tsx';
import { Notice } from '../../../ui/Notice.tsx';
import { notify, type ActionVerb } from '../../../ui/notify.ts';
import { Page } from '../../../ui/Page.tsx';
import { PageHeader } from '../../../ui/PageHeader.tsx';
import { permissionGate } from '../../../ui/permissionGate.ts';
import { PermissionGate } from '../../../ui/PermissionGate.tsx';
import { Section, SectionDescription } from '../../../ui/Section.tsx';
import { useEnvironments } from '../api.ts';
import classes from '../Clusters.module.css';
import styles from '../RemoveClusterSection.module.css';
import {
  useCheckEdit,
  useClusterKindList,
  useEditPluginCluster,
  useMovePluginCluster,
  usePluginCluster,
  useRemovalPreview,
  useRemovePluginCluster,
  type PluginClusterDetail,
  type PluginClusterKind,
  type PluginClusterRemoval,
} from './api.ts';
import { KindConnectionForm } from './KindConnectionForm.tsx';
import { SIGN_IN, SIGN_IN_FIELDS, valuesOf } from './kindForm.ts';
import { PluginUnavailableNotice } from './PluginUnavailableNotice.tsx';

const SAVE: ActionVerb = { verb: 'Save', past: 'Saved', progressive: 'Saving' };
const MOVE: ActionVerb = { verb: 'Move', past: 'Moved', progressive: 'Moving' };
const REMOVE: ActionVerb = { verb: 'Remove', past: 'Removed', progressive: 'Removing' };

/** What is stored, as facts: for someone who may not change it, and while the plugin that knows the fields does not run. */
function StoredConnection({
  detail,
  kind,
}: Readonly<{ detail: PluginClusterDetail; kind: PluginClusterKind | undefined }>) {
  const labels = new Map([
    ...Object.entries(SIGN_IN_FIELDS),
    ...[...(kind?.auth.flatMap((auth) => auth.fields) ?? []), ...(kind?.fields ?? [])].map(
      (f) => [f.name, f.label] as const,
    ),
  ]);
  const items: DescriptionItem[] = [
    { term: 'Name', value: detail.summary.name },
    { term: 'Description', value: detail.summary.description || 'None' },
    ...Object.entries(detail.config).map(([name, value]) => ({ term: labels.get(name) ?? name, value: String(value) })),
    { term: 'Sign-in', value: SIGN_IN[detail.authType] ?? detail.authType },
    ...(detail.secretsSet ?? []).map((name) => ({ term: labels.get(name) ?? name, value: 'Stored' })),
    ...(detail.certificate ? [{ term: 'Certificate', value: detail.certificate }] : []),
  ];
  return <DescriptionList label="Connection" items={items} />;
}

function Connection({ detail }: Readonly<{ detail: PluginClusterDetail }>) {
  const id = detail.summary.id;
  const kinds = useClusterKindList();
  const { can, loading } = useCan();
  const gate = permissionGate(can('cluster:write', id), 'Change the connection', { loading });
  const kind = kinds.data?.find((candidate) => candidate.kind === detail.summary.kind);
  const check = useCheckEdit(id);
  const save = useEditPluginCluster(id);
  // The form keeps what it was opened with: a refresh in the background never takes away what is being typed.
  const [base, setBase] = useState(detail);

  if (detail.summary.pluginState !== 'RUNNING' || gate.kind === 'blocked') {
    return (
      <Stack gap="md">
        <StoredConnection detail={detail} kind={kind} />
        {gate.kind === 'blocked' ? (
          <Text size="xs" c="dimmed">
            {gate.reason}
          </Text>
        ) : null}
      </Stack>
    );
  }
  if (kinds.isError && !kind) return <ErrorState error={kinds.error} onRetry={() => void kinds.refetch()} />;
  if (!kind) {
    return kinds.isPending ? (
      <LoadingState label="Loading the fields" blockSize="24rem" />
    ) : (
      <StoredConnection detail={detail} kind={undefined} />
    );
  }

  return (
    <>
      <SectionDescription>Check a change first. A new address needs its secrets again.</SectionDescription>
      {detail.revision > base.revision ? (
        <Notice
          tone="warning"
          title="Somebody changed this connection"
          action={
            <Button
              size="xs"
              variant="default"
              onClick={() => {
                check.reset();
                save.reset();
                setBase(detail);
              }}
            >
              Show the new values
            </Button>
          }
        >
          What you typed here is not saved, and is lost when you show them.
        </Notice>
      ) : null}
      <div className={classes.register}>
        <KindConnectionForm
          key={base.revision}
          kind={kind}
          initial={valuesOf(kind, base)}
          stored={{ names: base.secretsSet ?? [], lost: base.secretsSet === null }}
          editing
          bodyOf={(values, connection) => ({
            revision: base.revision,
            name: values.name.trim(),
            description: values.description.trim(),
            ...connection,
          })}
          check={check}
          save={save}
          saveLabel="Save connection"
          gate={{ what: 'changing the connection', verdict: gate }}
          onSaved={(saved) => {
            notify.succeeded({ action: SAVE, subject: `the connection of ${saved.summary.name}` });
            check.reset();
            setBase(saved);
          }}
        />
      </div>
    </>
  );
}

function Environment({ detail }: Readonly<{ detail: PluginClusterDetail }>) {
  const { id, name, environmentId } = detail.summary;
  const environments = useEnvironments();
  const move = useMovePluginCluster(id);
  const { can, loading } = useCan();
  const gate = permissionGate(can('cluster:write', id), 'Move the cluster', { loading });
  const stored = environmentId ?? null;
  const [chosen, setChosen] = useState<string | null>(stored);
  const options = (environments.data ?? []).map((e) => ({ value: e.id, label: e.name }));

  if (!can('environment:read')) {
    return (
      <Text size="sm" c="dimmed">
        Reading environments needs the <code>environment:read</code> permission.
      </Text>
    );
  }
  if (environments.isError && !environments.data) {
    return <ErrorState error={environments.error} onRetry={() => void environments.refetch()} />;
  }
  return (
    <Stack gap="md" className={classes.register}>
      <SectionDescription>Roles given for an environment apply to every cluster in it.</SectionDescription>
      <Select
        label="Environment"
        placeholder="None"
        data={options}
        value={chosen}
        onChange={setChosen}
        clearable={chosen !== null}
        disabled={gate.kind === 'blocked' || options.length === 0}
      />
      {move.isError ? <ErrorState variant="inline" error={move.error} /> : null}
      <Group>
        <PermissionGate what="moving the cluster" verdict={gate}>
          <Button
            disabled={gate.kind === 'blocked' || chosen === stored}
            loading={move.isPending}
            onClick={() =>
              move.mutate(chosen, { onSuccess: () => notify.succeeded({ action: MOVE, subject: `cluster ${name}` }) })
            }
          >
            Save environment
          </Button>
        </PermissionGate>
      </Group>
    </Stack>
  );
}

const counted = (n: number, one: string, many: string) => `${n} ${n === 1 ? one : many}`;

/** What goes with the cluster, counted; null when nothing does. */
function takenWords({ roleGrants, tokenGrants, alertRules }: PluginClusterRemoval): string | null {
  const parts = [
    roleGrants > 0 ? counted(roleGrants, 'role assignment', 'role assignments') : null,
    tokenGrants > 0 ? counted(tokenGrants, 'API key permission', 'API key permissions') : null,
    alertRules > 0 ? counted(alertRules, 'alert rule', 'alert rules') : null,
  ].filter((part) => part !== null);
  if (parts.length === 0) return null;
  const last = parts.pop();
  return parts.length > 0 ? `${parts.join(', ')} and ${last}` : (last ?? null);
}

function Remove({ detail }: Readonly<{ detail: PluginClusterDetail }>) {
  const { id, name } = detail.summary;
  const [confirming, setConfirming] = useState(false);
  const preview = useRemovalPreview(id, confirming);
  const remove = useRemovePluginCluster(id);
  const navigate = useNavigate();
  const { can, loading } = useCan();
  const gate = permissionGate(can('cluster:write', id), 'Remove the cluster', { loading });

  const taken = preview.data ? takenWords(preview.data) : null;
  let effect = 'Counting what goes with it…';
  if (preview.isError) effect = 'What goes with it could not be counted.';
  else if (preview.data) effect = taken ? `Also removes ${taken}.` : 'No access or alert rule goes with it.';

  return (
    <div className={styles.danger}>
      <Stack gap="sm">
        <Text size="sm">
          Removing <strong>{name}</strong> deletes what is kept for it:
        </Text>
        <List size="sm" spacing={2}>
          <List.Item>its connection and stored secrets;</List.Item>
          <List.Item>the access given on it, and its alert rules.</List.Item>
        </List>
        <Text size="sm">The service itself does not change. The audit log is kept.</Text>
        <Group>
          <PermissionGate what="removing the cluster" verdict={gate}>
            <Button
              variant="danger"
              disabled={gate.kind === 'blocked'}
              onClick={() => {
                remove.reset();
                setConfirming(true);
              }}
            >
              Remove cluster…
            </Button>
          </PermissionGate>
        </Group>
      </Stack>
      <ConfirmDialog
        opened={confirming}
        onClose={() => setConfirming(false)}
        title="Remove cluster"
        consequence={
          <Stack gap="xs">
            <span>
              Deletes the registration and secrets of <strong>{name}</strong>. {effect}
            </span>
            {remove.isError ? <ErrorState variant="inline" error={remove.error} /> : null}
          </Stack>
        }
        confirmLabel="Remove cluster"
        tone="danger"
        pending={remove.isPending || (confirming && preview.isPending)}
        onConfirm={() =>
          remove.mutate(undefined, {
            onSuccess: () => {
              notify.succeeded({ action: REMOVE, subject: `cluster ${name}` });
              setConfirming(false);
              void navigate({ to: '/clusters' });
            },
          })
        }
      />
    </div>
  );
}

/** The settings of a cluster whose kind a plugin adds: its connection, its environment, and removing it, last. */
export function KindSettings({ clusterId }: Readonly<{ clusterId: string }>) {
  const cluster = usePluginCluster(clusterId);
  useTitlePart('cluster', cluster.data?.summary.name);
  const detail = cluster.data;

  let body;
  if (unreadable(cluster)) body = <ErrorState error={cluster.error} onRetry={() => void cluster.refetch()} />;
  else if (!detail) body = <LoadingState label="Loading the cluster's settings" blockSize="32rem" />;
  else {
    const sections = [
      { id: 'connection', title: 'Connection', content: <Connection detail={detail} /> },
      {
        id: 'environment',
        title: 'Environment',
        content: <Environment key={detail.summary.environmentId ?? 'none'} detail={detail} />,
      },
      { id: 'remove', title: 'Remove cluster', content: <Remove detail={detail} /> },
    ];
    body = (
      <>
        <PluginUnavailableNotice cluster={detail.summary} />
        <SectionNav
          label="Cluster settings sections"
          groups={[
            {
              ...CLUSTER_SETTINGS_GROUPS[0],
              tabs: sections.map(({ id, title, content }) => ({
                id,
                title,
                panel: <Section title={title}>{content}</Section>,
              })),
            },
          ]}
        />
      </>
    );
  }
  return (
    <Page>
      <PageHeader title="Settings" description="This cluster's connection and where it belongs." />
      {body}
    </Page>
  );
}
