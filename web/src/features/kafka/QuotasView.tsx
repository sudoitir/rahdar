import { useMemo, useState } from 'react';
import { Group, Button, Select, Stack, Text, TextInput } from '@mantine/core';
import { useDebouncedCallback } from '@mantine/hooks';
import { useNavigate, useParams, useSearch } from '@tanstack/react-router';

import { featureGate } from '../../kernel/auth/featureGate.ts';
import { operationOf } from '../../kernel/api/request.ts';
import { useCan } from '../../kernel/auth/useCan.ts';
import { FEATURE } from '../../kernel/clusterFeatureIds.ts';
import { useClusterFeature } from '../../kernel/shell/useClusterFeature.ts';
import { ConfirmDialog } from '../../ui/ConfirmDialog.tsx';
import { EmptyState } from '../../ui/EmptyState.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { ChangeFailure, StaleBanner, isStale } from './ChangeFailure.tsx';
import { Notice } from '../../ui/Notice.tsx';
import { heldOf } from '../../ui/held.ts';
import { HeldRequestLink } from '../../ui/HeldRequestLink.tsx';
import { notify, type ActionVerb } from '../../ui/notify.ts';
import { Page } from '../../ui/Page.tsx';
import { PageHeader } from '../../ui/PageHeader.tsx';
import { PermissionGate } from '../../ui/PermissionGate.tsx';
import { StatusBadge } from '../../ui/StatusBadge.tsx';
import { Toolbar } from '../../ui/Toolbar.tsx';
import { DataTable, type Column } from '../../ui/table/index.ts';
import { QuotaEditDialog } from './QuotaEditDialog.tsx';
import { quotaColumns } from './quotaColumns.tsx';
import { capital, isDefault, limitWords } from './quotaWords.ts';
import {
  keyLabel,
  useApplyQuota,
  usePreviewQuota,
  useQuotas,
  type Quota,
  type QuotaChange,
  type QuotaPreview,
} from './quotasApi.ts';
import type { QuotasSearch } from './search.ts';

const APPLY: ActionVerb = { verb: 'Apply', past: 'Applied', progressive: 'Applying' };

const TYPES = [
  { value: 'user', label: 'Users' },
  { value: 'client-id', label: 'Client ids' },
  { value: 'ip', label: 'Addresses' },
];

const CHANGE_COLUMNS: Column<QuotaPreview['changes'][number]>[] = [
  { id: 'key', header: 'Limit', accessor: (c) => keyLabel(c.key), kind: 'identifier', priority: 'essential' },
  {
    id: 'before',
    header: 'Before',
    accessor: (c) => limitWords(c.key, c.before),
    kind: 'code',
    priority: 'essential',
  },
  {
    id: 'after',
    header: 'After',
    accessor: (c) => limitWords(c.key, c.after),
    kind: 'code',
    priority: 'essential',
  },
  {
    id: 'check',
    header: 'Check',
    accessor: (c) => c.error ?? 'Accepted',
    cell: (c) => (c.error ? <StatusBadge tone="danger">{c.error}</StatusBadge> : 'Accepted'),
    kind: 'text',
    priority: 'essential',
    wrap: true,
  },
];

const baseAffectedColumns = (): Column<QuotaPreview['affected'][number]>[] => [
  {
    id: 'label',
    header: 'Entity',
    accessor: (a) => capital(a.label),
    kind: 'identifier',
    priority: 'essential',
    wrap: true,
  },
  {
    id: 'before',
    header: 'Before',
    accessor: (a) => limitWords(a.key, a.before),
    kind: 'code',
    priority: 'essential',
  },
  {
    id: 'after',
    header: 'After',
    accessor: (a) => limitWords(a.key, a.after),
    kind: 'code',
    priority: 'essential',
  },
  {
    id: 'from',
    header: 'Comes from',
    min: 12,
    accessor: (a) => a.from ?? '',
    kind: 'text',
    priority: 'essential',
    wrap: true,
  },
];

/** The affected entities, with the limit named only when the change touches more than one: with one, the line above says it. */
function affectedColumns(showLimit: boolean): Column<QuotaPreview['affected'][number]>[] {
  const columns = baseAffectedColumns();
  if (showLimit) {
    columns.splice(1, 0, {
      id: 'key',
      header: 'Limit',
      accessor: (a) => keyLabel(a.key),
      kind: 'text',
      priority: 'essential',
      wrap: true,
    });
  }
  return columns;
}

function applyBlocked(invalid: boolean): string | undefined {
  if (invalid) return 'The cluster rejects at least one limit. Fix it, then review again.';
  return undefined;
}

/** How many entities feel the change, or why that is not known: an absent number would read as none. */
function ReachNote({ preview }: Readonly<{ preview: QuotaPreview }>) {
  if (preview.affectedCount === null) {
    return (
      <Notice tone="info" title="How many are affected is not known">
        {preview.affectedNote ?? 'The cluster cannot list the entities this reaches.'}
      </Notice>
    );
  }
  const noun = preview.affectedCount === 1 ? 'entity' : 'entities';
  return (
    <Text size="sm" role="status">
      {preview.affectedCount} {noun} affected.
    </Text>
  );
}

function quotaEmpty(filtered: boolean, onClear: () => void) {
  if (filtered) {
    return (
      <EmptyState
        kind="filtered"
        title="No quota matches this filter"
        description="Quotas may still exist; none of them match the filter."
        onClearFilters={onClear}
      />
    );
  }
  return (
    <EmptyState
      kind="empty"
      title="No client quotas"
      description="A quota limits how fast a user, a client id or an address may produce, consume or open connections. With none, the cluster does not throttle them."
    />
  );
}

/**
 * The client quotas of a Kafka cluster. A change is read back as a review first (each limit before and after, the entities
 * it reaches, and a note where the cluster cannot count them), then applied by holding, against the state the review read.
 */
export function QuotasView() {
  const { clusterId } = useParams({ strict: false }) as { clusterId: string };
  const search = useSearch({ strict: false }) as QuotasSearch;
  const navigate = useNavigate();
  // The kind is asked of the cluster; a name is matched here, because the API takes a name only with an exact kind.
  const quotas = useQuotas(clusterId, { type: search.type });
  const preview = usePreviewQuota(clusterId);
  const apply = useApplyQuota(clusterId);
  const { can, loading } = useCan();
  const manage = useClusterFeature(clusterId, FEATURE.kafkaQuotasManage);
  // A cluster that cannot alter quotas does not offer the controls; a missing permission leaves them disabled.
  const gate = featureGate(manage, can('quota:write', clusterId), 'Change client quotas', { loading });
  const [name, setName] = useState(search.name ?? '');
  const [editing, setEditing] = useState<{ quota: Quota | null } | null>(null);
  const [change, setChange] = useState<QuotaChange | null>(null);
  const [reviewed, setReviewed] = useState<QuotaPreview | null>(null);
  // Quotas whose change waits for a second person, by label, with the request: no second submit meanwhile.
  const [waiting, setWaiting] = useState<Record<string, string>>({});

  const write = (patch: QuotasSearch) =>
    void navigate({ to: '.', search: (prev: Record<string, unknown>) => ({ ...prev, ...patch }) });
  const writeName = useDebouncedCallback((v: string) => write({ name: v || undefined }), 250);

  const needle = (search.name ?? '').trim().toLowerCase();
  const rows = (quotas.data?.data ?? []).filter((q) => !needle || q.label.toLowerCase().includes(needle));
  const filtered = Boolean(search.type || search.name);
  const manyLimits = new Set(reviewed?.affected.map((a) => a.key)).size > 1;
  const reviewAffectedColumns = useMemo(() => affectedColumns(manyLimits), [manyLimits]);
  const columns = useMemo(() => quotaColumns(gate, (quota) => setEditing({ quota }), waiting), [gate, waiting]);

  const reach = reviewed && change ? { lowers: reviewed.lowers, removes: change.remove.length > 0 } : null;
  const subject = editing?.quota ? capital(editing.quota.label) : 'the new quota';
  const touchesDefault = change ? isDefault(change.entity) : false;
  const destructive = Boolean(reach && (reach.lowers || reach.removes || touchesDefault));

  const review = (next: QuotaChange) =>
    preview.mutate(next, {
      onSuccess: (p) => {
        setChange(next);
        setReviewed(p);
      },
    });
  const closeReview = () => {
    setReviewed(null);
    apply.reset();
  };
  const closeAll = () => {
    closeReview();
    setChange(null);
    setEditing(null);
    preview.reset();
  };
  const stale = isStale(apply.error);
  const again = (next: QuotaChange) => {
    apply.reset();
    review(next);
  };
  const failure = apply.error && !isStale(apply.error) && !heldOf(apply.error) ? apply.error : null;
  const run = () => {
    if (!reviewed || !change) return;
    apply.mutate(
      { ...change, etag: reviewed.etag },
      {
        onSuccess: (done) => {
          notify.succeeded({ action: APPLY, subject: `the quota of ${subject}`, operation: operationOf(done) });
          closeAll();
        },
        onError: (error) => {
          if (isStale(error)) return;
          const heldRequest = heldOf(error);
          if (heldRequest && editing?.quota) setWaiting((w) => ({ ...w, [editing.quota!.label]: heldRequest.id }));
          // A failure is told in the dialog, beside what was asked; only a held change leaves with a toast.
          if (heldRequest) {
            notify.settle(error, {
              action: APPLY,
              subject: `the quota of ${subject}`,
              cause: error.message,
              next: 'Check the audit log for what ran, then try again.',
              onHeld: closeAll,
            });
          }
        },
      },
    );
  };

  return (
    <Page fill>
      <PageHeader
        title="Client quotas"
        description="How much each user, client id or address may produce, consume or request. Change a limit, review who it reaches, then apply it."
        actions={
          gate ? (
            <Group justify="flex-end" wrap="nowrap" miw="11rem">
              <PermissionGate verdict={gate} what="adding a quota">
                <Button size="xs" disabled={gate.kind === 'blocked'} onClick={() => setEditing({ quota: null })}>
                  New quota
                </Button>
              </PermissionGate>
            </Group>
          ) : null
        }
      />
      {Object.entries(waiting).map(([label, id]) => (
        <Notice key={label} tone="info" title="Waiting for approval" action={<HeldRequestLink id={id} />}>
          The change to {capital(label)} waits for a second person. Nothing is applied until it is approved.
        </Notice>
      ))}
      <Toolbar
        label="Quota filters"
        start={
          <>
            <Select
              label="Applies to"
              placeholder="Any kind"
              size="xs"
              w="11rem"
              clearable
              data={TYPES}
              value={search.type ?? null}
              onChange={(value) => write({ type: value ?? undefined })}
            />
            <TextInput
              label="Name"
              size="xs"
              w="13rem"
              value={name}
              onChange={(e) => {
                setName(e.currentTarget.value);
                writeName(e.currentTarget.value);
              }}
            />
          </>
        }
      />
      <DataTable
        label="Client quotas"
        storageKey="kafka.quotas"
        height="fill"
        columns={columns}
        data={rows}
        rowKey={(q) => q.label}
        loading={quotas.isPending}
        error={quotas.isError ? <ErrorState error={quotas.error} onRetry={() => void quotas.refetch()} /> : undefined}
        empty={quotaEmpty(filtered, () => {
          setName('');
          write({ type: undefined, name: undefined });
        })}
      />

      {quotas.data?.truncated ? (
        <Notice tone="warning" title="Not every quota is listed">
          The cluster has more quotas than this list shows. Filter by kind or name to find the one you need.
        </Notice>
      ) : null}

      <QuotaEditDialog
        quota={editing?.quota ?? null}
        opened={editing !== null && reviewed === null}
        pending={preview.isPending}
        error={preview.error}
        onClose={closeAll}
        onReview={review}
      />

      <ConfirmDialog
        scroll="dialog"
        opened={reviewed !== null}
        onClose={closeAll}
        title={`Apply the quota change to ${subject}`}
        size="lg"
        hold
        tone={destructive ? 'danger' : 'default'}
        confirmLabel="Apply the change"
        blocked={applyBlocked(
          reviewed ? !reviewed.valid || reviewed.errors.length > 0 || reviewed.changes.some((c) => c.error) : false,
        )}
        disarmed={stale || failure !== null}
        pending={apply.isPending}
        onConfirm={run}
        consequence={
          <Stack gap="sm">
            {stale && change ? <StaleBanner what="quotas" onReviewAgain={() => again(change)} /> : null}
            {failure && change ? (
              <ChangeFailure error={failure} sentTo="The Kafka cluster" onReviewAgain={() => again(change)} />
            ) : null}
            {reviewed?.words.map((line) => (
              <Text key={line} size="sm">
                {line}
              </Text>
            ))}
            {reviewed && reviewed.errors.length > 0 ? (
              <Notice tone="warning" title="The cluster refuses this change">
                {reviewed.errors.join(' ')}
              </Notice>
            ) : null}
            {reviewed ? <ReachNote preview={reviewed} /> : null}
            <DataTable
              variant="static"
              columnsMenu={false}
              stickyHeader={false}
              label="Limits to change"
              storageKey="kafka.quotas.review"
              columns={CHANGE_COLUMNS}
              data={reviewed?.changes ?? []}
              rowKey={(c) => c.key}
              height={{ maxRows: 8 }}
              empty={null}
            />
            {reviewed && reviewed.affected.length > 0 ? (
              <DataTable
                variant="static"
                columnsMenu={false}
                stickyHeader={false}
                label="Entities affected"
                storageKey="kafka.quotas.affected"
                columns={reviewAffectedColumns}
                data={reviewed.affected}
                rowKey={(a) => `${a.label}/${a.key}`}
                height={{ maxRows: 8 }}
                empty={null}
              />
            ) : null}
          </Stack>
        }
      />
    </Page>
  );
}
