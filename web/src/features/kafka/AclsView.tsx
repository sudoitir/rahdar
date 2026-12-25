import { useMemo, useRef, useState } from 'react';
import { Button, Select, Stack, Text, TextInput } from '@mantine/core';
import { useForm } from '@mantine/form';
import { useDebouncedCallback } from '@mantine/hooks';
import { useNavigate, useParams, useSearch } from '@tanstack/react-router';

import { useCan } from '../../kernel/auth/useCan.ts';
import { PermissionGate } from '../../ui/PermissionGate.tsx';
import { permissionGate, type GateVerdict } from '../../ui/permissionGate.ts';
import { ConfirmDialog } from '../../ui/ConfirmDialog.tsx';
import { EmptyState } from '../../ui/EmptyState.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { ChangeFailure, OutcomeBanner, StaleBanner, isStale } from './ChangeFailure.tsx';
import { CauseText, causeOf } from './causeWords.tsx';
import { focusFirstInvalid } from '../../ui/formErrors.ts';
import { Notice } from '../../ui/Notice.tsx';
import { isKafkaAclRefusal } from './aclRefusal.ts';
import { KafkaAclNotice } from './KafkaAclNotice.tsx';
import { heldOf } from '../../ui/held.ts';
import { HeldRequestLink } from '../../ui/HeldRequestLink.tsx';
import { notify, type ActionVerb } from '../../ui/notify.ts';
import { Page } from '../../ui/Page.tsx';
import { PageHeader } from '../../ui/PageHeader.tsx';
import { StatusBadge } from '../../ui/StatusBadge.tsx';
import { Toolbar } from '../../ui/Toolbar.tsx';
import { DataTable, type Column } from '../../ui/table/index.ts';
import type { AclSearch } from './search.ts';
import {
  useAcls,
  useApplyAcls,
  usePreviewAcls,
  type Acl,
  type AclBindingResult,
  type AclChange,
  type AclPreview,
  type AclResult,
} from './api.ts';
import { formatNumber } from '../../ui/number.ts';

type BindingResult = AclBindingResult;

const OUTCOME_WORDS: Record<BindingResult['outcome'], string> = {
  applied: 'Done',
  failed: 'Failed',
  unknown: 'Not confirmed',
  'not-attempted': 'Not attempted',
};

const UNCONFIRMED = 'Kafka did not confirm it, so it may have happened. Review again to see.';

/** What each binding of a partly applied change came to, so what to redo is read, not guessed. */
const RESULT_COLUMNS: Column<BindingResult>[] = [
  {
    id: 'change',
    header: 'Change',
    accessor: (b) => (b.action === 'add' ? 'Add' : 'Remove'),
    kind: 'status',
    priority: 'essential',
  },
  { id: 'what', header: 'ACL', accessor: (b) => words(b.acl), kind: 'text', priority: 'essential', wrap: true },
  { id: 'outcome', header: 'Result', accessor: (b) => OUTCOME_WORDS[b.outcome], kind: 'status', priority: 'essential' },
  {
    id: 'cause',
    header: 'Why',
    accessor: (b) => {
      if (b.outcome === 'unknown') return UNCONFIRMED;
      return b.outcome === 'failed' ? `Kafka refused: ${causeOf(b.cause ?? '').plain}` : '';
    },
    cell: (b) => {
      if (b.outcome === 'not-attempted') return 'Not run: an earlier change stopped it.';
      if (b.outcome === 'unknown') return UNCONFIRMED;
      return b.outcome === 'failed' ? <CauseText raw={b.cause ?? 'No reason given.'} prefix="Kafka refused:" /> : '';
    },
    kind: 'text',
    priority: 'essential',
    wrap: true,
  },
];

const APPLY: ActionVerb = { verb: 'Apply', past: 'Applied', progressive: 'Applying' };

const OPERATIONS = [
  'all',
  'read',
  'write',
  'create',
  'delete',
  'alter',
  'describe',
  'cluster_action',
  'describe_configs',
  'alter_configs',
  'idempotent_write',
];
const RESOURCE_TYPES = ['topic', 'group', 'cluster', 'transactional_id', 'delegation_token'];

const key = (a: Acl) =>
  [a.principal, a.host, a.operation, a.permission, a.resourceType, a.pattern, a.name].join('\u0000');
const words = (a: Acl) =>
  `${a.permission === 'deny' ? 'Deny' : 'Allow'} ${a.principal} ${a.operation.toUpperCase()} on ${a.resourceType} ${a.name}`;

const EMPTY_ACL: Acl = {
  principal: '',
  host: '*',
  operation: 'read',
  permission: 'allow',
  resourceType: 'topic',
  pattern: 'literal',
  name: '',
};

/** The rows left after one ACL is taken back out of the removals. */
function withoutAcl(acl: Acl) {
  const id = key(acl);
  return (rows: Acl[]) => rows.filter((row) => key(row) !== id);
}

function permissionWord(acl: Acl): 'Deny' | 'Allow' {
  return acl.permission === 'deny' ? 'Deny' : 'Allow';
}

/** The principal, with what is pending for the rule beside it in words. */
function principalWords(acl: Acl, removing: ReadonlySet<string>, held: ReadonlySet<string>): string {
  if (removing.has(key(acl))) return `${acl.principal} (removing)`;
  if (held.has(key(acl))) return `${acl.principal} (held)`;
  return acl.principal;
}

function aclColumns(
  removing: ReadonlySet<string>,
  held: ReadonlySet<string>,
  gate: GateVerdict,
  onKeep: (acl: Acl) => void,
  onRemove: (acl: Acl) => void,
): Column<Acl>[] {
  return [
    {
      id: 'principal',
      header: 'Principal',
      accessor: (acl) => principalWords(acl, removing, held),
      cell: (acl) =>
        removing.has(key(acl)) ? (
          <>
            <Text span size="sm" td="line-through">
              {acl.principal}
            </Text>{' '}
            (removing)
          </>
        ) : (
          principalWords(acl, removing, held)
        ),
      kind: 'identifier',
      priority: 'essential',
    },
    {
      id: 'permission',
      header: 'Permission',
      accessor: permissionWord,
      cell: (acl) => <StatusBadge tone="neutral">{permissionWord(acl)}</StatusBadge>,
      kind: 'status',
      badge: true,
      priority: 'essential',
    },
    {
      id: 'operation',
      header: 'Operation',
      accessor: (acl) => acl.operation.toUpperCase(),
      kind: 'status',
      priority: 'essential',
    },
    {
      id: 'type',
      header: 'Resource',
      accessor: (acl) => acl.resourceType.toLowerCase(),
      kind: 'status',
      priority: 'high',
    },
    { id: 'pattern', header: 'Match', accessor: (acl) => acl.pattern.toLowerCase(), kind: 'status', priority: 'low' },
    { id: 'name', header: 'Name', accessor: (acl) => acl.name, kind: 'identifier', priority: 'essential' },
    { id: 'host', header: 'Host', accessor: (acl) => acl.host, kind: 'code', priority: 'low' },
    {
      id: 'remove',
      header: 'Change',
      // What the cell shows, so the column is wide enough for "Undo".
      accessor: (acl) => (removing.has(key(acl)) ? 'Undo' : 'Remove'),
      cell: (acl) =>
        held.has(key(acl)) ? (
          <StatusBadge tone="info">Held</StatusBadge>
        ) : removing.has(key(acl)) ? (
          <Button
            size="compact-xs"
            variant="subtle"
            aria-label={`Undo removing ${words(acl)}`}
            onClick={() => onKeep(acl)}
          >
            Undo
          </Button>
        ) : (
          <PermissionGate verdict={gate} what="removing an ACL">
            <Button
              size="compact-xs"
              variant="subtle"
              disabled={gate.kind === 'blocked'}
              aria-label={`Remove ${words(acl)}`}
              onClick={() => onRemove(acl)}
            >
              Remove
            </Button>
          </PermissionGate>
        ),
      kind: 'status',
      priority: 'essential',
    },
  ];
}

/** How many ACL changes are waiting, for the toolbar. */
function reviewWords(pending: number): string {
  if (pending === 0) return 'No changes yet';
  const noun = pending === 1 ? 'change' : 'changes';
  return `${pending} ${noun} to review`;
}

function addsTitle(count: number): string {
  const noun = count === 1 ? 'ACL' : 'ACLs';
  return `${formatNumber(count)} ${noun} to add`;
}

/** The empty table: nothing matching the filter, or genuinely no ACLs. */
function aclEmpty(filtered: boolean, onClear: () => void) {
  if (filtered) {
    return (
      <EmptyState
        kind="filtered"
        title="No ACL matches this filter"
        description="ACLs may still exist; none of them match the filter."
        onClearFilters={onClear}
      />
    );
  }
  return (
    <EmptyState
      kind="empty"
      title="No ACLs"
      description="With none, an authorising cluster refuses everything it does not allow by other means."
    />
  );
}

/** The dialog that adds one ACL to the pending changes. */
function AddAclDialog({
  opened,
  onClose,
  onAdd,
}: Readonly<{ opened: boolean; onClose: () => void; onAdd: (a: Acl) => void }>) {
  const form = useForm<Acl>({
    initialValues: EMPTY_ACL,
    validateInputOnBlur: true,
    validate: {
      principal: (v) => (/^[A-Za-z]+:.+/.test(v.trim()) ? null : 'Write the principal as Type:name, such as User:app.'),
      name: (v) => (v.trim() ? null : 'Enter the name of the resource, or * for all of them.'),
      host: (v) => (v.trim() ? null : 'Enter the host, or * for any.'),
    },
  });
  const submit = form.onSubmit((values) => {
    onAdd({ ...values, principal: values.principal.trim(), name: values.name.trim(), host: values.host.trim() });
    form.reset();
    onClose();
  }, focusFirstInvalid(form.getInputNode));
  return (
    <ConfirmDialog
      scroll="dialog"
      opened={opened}
      onClose={onClose}
      title="Add an ACL"
      confirmLabel="Add to the changes"
      onConfirm={() => submit()}
      consequence={
        <Stack gap="sm">
          <Text size="sm">Nothing is changed yet: the ACL joins the changes you review before applying.</Text>
          <Select
            label="Resource type"
            data={RESOURCE_TYPES}
            allowDeselect={false}
            data-autofocus
            {...form.getInputProps('resourceType')}
          />
          <TextInput label="Resource name" {...form.getInputProps('name')} />
          <Select
            label="Name match"
            data={['literal', 'prefixed']}
            allowDeselect={false}
            {...form.getInputProps('pattern')}
          />
          <TextInput label="Principal" placeholder="e.g. User:app" {...form.getInputProps('principal')} />
          <TextInput label="Host" {...form.getInputProps('host')} />
          <Select
            label="Permission"
            data={[
              { value: 'allow', label: 'Allow' },
              { value: 'deny', label: 'Deny' },
            ]}
            allowDeselect={false}
            {...form.getInputProps('permission')}
          />
          <Select
            label="Operation"
            data={OPERATIONS.map((o) => ({ value: o, label: o.toUpperCase() }))}
            allowDeselect={false}
            {...form.getInputProps('operation')}
          />
        </Stack>
      }
    />
  );
}

/**
 * The ACLs of a Kafka cluster. A cluster with no authoriser does not offer the page: the ledger hides the entry.
 * Additions and removals are collected, reviewed for the access each principal would gain and lose (a DENY
 * overrides an ALLOW and is noted), and applied against the state the review read.
 */
export function AclsView() {
  const { clusterId } = useParams({ strict: false }) as { clusterId: string };
  const search = useSearch({ strict: false }) as AclSearch;
  const navigate = useNavigate();
  const acls = useAcls(clusterId, search);
  const previewAcls = usePreviewAcls(clusterId);
  const applyAcls = useApplyAcls(clusterId);
  const { can, loading } = useCan();
  // Kafka refusing the account its own ACL list is a fact about the account, said once and kept beside every control.
  const refused = acls.isError && isKafkaAclRefusal(acls.error);
  const refusal = 'Kafka does not let this account list ACLs.';
  const permitted = permissionGate(can('access-rule:write', clusterId), 'Change ACLs', { loading });
  const gate: GateVerdict = useMemo(
    () => (refused ? { kind: 'blocked', reason: refusal } : permitted),
    [refused, permitted],
  );
  const [principal, setPrincipal] = useState(search.principal ?? '');
  const [resource, setResource] = useState(search.resource ?? '');
  const [adds, setAdds] = useState<Acl[]>([]);
  const [removes, setRemoves] = useState<Acl[]>([]);
  const [adding, setAdding] = useState(false);
  const [reviewed, setReviewed] = useState<AclPreview | null>(null);
  const [waiting, setWaiting] = useState<string | null>(null);
  // The result of an apply that reached only some of the bindings: kept in the dialog until it is read.
  const [partial, setPartial] = useState<AclResult | null>(null);
  // The rules whose removal waits for approval: marked in the list, and not offered a second time.
  const [heldKeys, setHeldKeys] = useState<ReadonlySet<string>>(new Set());
  const reviewButton = useRef<HTMLButtonElement>(null);

  const write = (patch: AclSearch) =>
    void navigate({ to: '.', search: (prev: Record<string, unknown>) => ({ ...prev, ...patch }) });
  const writePrincipal = useDebouncedCallback((v: string) => write({ principal: v || undefined }), 250);
  const writeResource = useDebouncedCallback((v: string) => write({ resource: v || undefined }), 250);

  const rows = acls.data?.pages.flatMap((p) => p.data) ?? [];
  const removing = useMemo(() => new Set(removes.map(key)), [removes]);
  const pending = adds.length + removes.length;
  const destructive = (reviewed?.losses.length ?? 0) > 0 || removes.length > 0;
  const staged: StagedAcl[] = [
    ...adds.map((acl) => ({ change: 'Adding' as const, acl })),
    ...removes.map((acl) => ({ change: 'Removing' as const, acl })),
  ];
  const change: AclChange = { add: adds, remove: removes };
  const filtered = Boolean(search.principal || search.resource);

  const columns = useMemo(
    () =>
      aclColumns(
        removing,
        heldKeys,
        gate,
        (acl) => setRemoves(withoutAcl(acl)),
        (acl) => setRemoves((rows) => [...rows, acl]),
      ),
    [removing, heldKeys, gate],
  );

  const failure = applyAcls.error && !isStale(applyAcls.error) && !heldOf(applyAcls.error) ? applyAcls.error : null;
  const stale = isStale(applyAcls.error);

  const review = () => previewAcls.mutate(change, { onSuccess: setReviewed });
  const close = () => {
    // The button that opened the review was busy (so disabled) while it was read, and focus left it: it is given back.
    window.setTimeout(() => reviewButton.current?.focus(), 0);
    // After a partial apply what applied is gone from the drafts and what did not stays, ready to be reviewed again.
    if (partial) keepUnapplied(partial);
    setReviewed(null);
    setPartial(null);
    previewAcls.reset();
    applyAcls.reset();
  };
  const keepUnapplied = (outcome: AclResult) => {
    const left = (action: 'add' | 'remove') =>
      new Set(outcome.bindings.filter((b) => b.action === action && b.outcome !== 'applied').map((b) => key(b.acl)));
    const addsLeft = left('add');
    const removesLeft = left('remove');
    setAdds((rows) => rows.filter((r) => addsLeft.has(key(r))));
    setRemoves((rows) => rows.filter((r) => removesLeft.has(key(r))));
  };
  /** Reads what is left to change afresh, in the same dialog, after a failure or a partial apply. */
  const reviewLeft = (outcome: AclResult | null) => {
    const next: AclChange = outcome
      ? {
          add: adds.filter((r) =>
            outcome.bindings.some((b) => b.action === 'add' && b.outcome !== 'applied' && key(b.acl) === key(r)),
          ),
          remove: removes.filter((r) =>
            outcome.bindings.some((b) => b.action === 'remove' && b.outcome !== 'applied' && key(b.acl) === key(r)),
          ),
        }
      : change;
    if (outcome) keepUnapplied(outcome);
    setPartial(null);
    applyAcls.reset();
    previewAcls.mutate(next, { onSuccess: setReviewed });
  };
  const run = () => {
    if (!reviewed) return;
    applyAcls.mutate(
      { ...change, etag: reviewed.etag },
      {
        onSuccess: (outcome) => {
          if (outcome.outcome === 'partial') {
            // The drafts stay until the result is read, so the dialog keeps naming the change it was asked to apply.
            setPartial(outcome);
            return;
          }
          notify.succeeded({ action: APPLY, subject: 'the ACL changes' });
          setAdds([]);
          setRemoves([]);
          close();
        },
        onError: (error) => {
          if (isStale(error)) return;
          const heldRequest = heldOf(error);
          if (heldRequest) {
            // The change waits elsewhere: the draft is cleared so it cannot be submitted a second time.
            setWaiting(heldRequest.id);
            setHeldKeys(new Set(removes.map(key)));
            setAdds([]);
            setRemoves([]);
          }
          // A failure is told in the dialog, beside what was asked: no toast over it. Only a held change leaves.
          if (heldRequest) {
            notify.settle(error, {
              action: APPLY,
              subject: 'the ACL changes',
              cause: error.message,
              next: 'Check the audit log for what ran, then try again.',
              onHeld: close,
            });
          }
        },
      },
    );
  };

  return (
    <Page fill>
      <PageHeader title="ACLs" description="Who may do what to which topic, group or the cluster." />
      <Toolbar
        label="ACL filters"
        start={
          <>
            <TextInput
              label="Principal"
              size="xs"
              w="13rem"
              disabled={refused}
              value={principal}
              placeholder="e.g. User:app"
              onChange={(e) => {
                setPrincipal(e.currentTarget.value);
                writePrincipal(e.currentTarget.value);
              }}
            />
            <TextInput
              label="Resource name"
              size="xs"
              w="13rem"
              disabled={refused}
              value={resource}
              onChange={(e) => {
                setResource(e.currentTarget.value);
                writeResource(e.currentTarget.value);
              }}
            />
          </>
        }
        end={
          <>
            <Text size="xs" c="dimmed" role="status">
              {reviewWords(pending)}
            </Text>
            {acls.hasNextPage ? (
              <Button
                size="xs"
                variant="default"
                loading={acls.isFetchingNextPage}
                onClick={() => void acls.fetchNextPage()}
              >
                Load more ACLs
              </Button>
            ) : null}
          </>
        }
        primary={
          <>
            <PermissionGate verdict={gate} what="adding an ACL">
              <Button size="xs" variant="default" disabled={gate.kind === 'blocked'} onClick={() => setAdding(true)}>
                Add an ACL
              </Button>
            </PermissionGate>
            <Button
              size="xs"
              variant="subtle"
              disabled={pending === 0}
              onClick={() => {
                setAdds([]);
                setRemoves([]);
              }}
            >
              Discard
            </Button>
            <Button
              ref={reviewButton}
              size="xs"
              disabled={pending === 0}
              loading={previewAcls.isPending}
              onClick={review}
            >
              Review changes
            </Button>
          </>
        }
      />
      {waiting ? (
        <Notice tone="info" title="Waiting for approval" action={<HeldRequestLink id={waiting} />}>
          Your ACL change waits for a second person. Nothing is applied until it is approved.
        </Notice>
      ) : null}
      {adds.length > 0 ? (
        <Notice tone="info" title={addsTitle(adds.length)}>
          <Stack gap="xs">
            {adds.map((a) => (
              <Text key={key(a)} size="sm">
                {words(a)}{' '}
                <Button
                  size="compact-xs"
                  variant="subtle"
                  onClick={() => setAdds((s) => s.filter((x) => key(x) !== key(a)))}
                  aria-label={`Drop ${words(a)}`}
                >
                  Drop
                </Button>
              </Text>
            ))}
          </Stack>
        </Notice>
      ) : null}
      {previewAcls.isError ? <ErrorState variant="inline" error={previewAcls.error} /> : null}
      {refused ? (
        <KafkaAclNotice clusterId={clusterId} what="list ACLs" needs="Describe on the cluster resource" />
      ) : (
        <DataTable
          label="ACLs"
          storageKey="kafka.acls"
          height="fill"
          columns={columns}
          data={rows}
          rowKey={key}
          loading={acls.isPending}
          error={
            acls.isError && !refused ? <ErrorState error={acls.error} onRetry={() => void acls.refetch()} /> : undefined
          }
          empty={aclEmpty(filtered, () => {
            setPrincipal('');
            setResource('');
            write({ principal: undefined, resource: undefined });
          })}
        />
      )}

      <AddAclDialog
        opened={adding}
        onClose={() => setAdding(false)}
        onAdd={(a) => setAdds((s) => (s.some((x) => key(x) === key(a)) ? s : [...s, a]))}
      />

      <ConfirmDialog
        scroll="dialog"
        opened={reviewed !== null}
        onClose={close}
        title={partial ? 'Result of the ACL change' : `Apply ${pending} ACL change${pending === 1 ? '' : 's'}`}
        size="lg"
        hold
        tone={destructive ? 'danger' : 'default'}
        confirmLabel={`Apply ${pending} change${pending === 1 ? '' : 's'}`}
        disarmed={stale || failure !== null}
        pending={applyAcls.isPending}
        onConfirm={run}
        resultOnly
        result={
          partial ? (
            <Stack gap="sm">
              <OutcomeBanner
                tone="warning"
                title={`Applied ${partial.bindings.filter((b) => b.outcome === 'applied').length} of ${partial.bindings.length} ACL changes`}
                onReviewAgain={() => reviewLeft(partial)}
              >
                {partial.added} added and {partial.removed} removed. The list says what the others came to.
              </OutcomeBanner>
              <DataTable
                variant="static"
                columnsMenu={false}
                stickyHeader={false}
                label="Result of each ACL change"
                columns={RESULT_COLUMNS}
                data={partial.bindings}
                rowKey={(b) => `${b.action}/${key(b.acl)}`}
                height={{ maxRows: 10 }}
                empty={null}
              />
            </Stack>
          ) : undefined
        }
        consequence={
          <Stack gap="sm">
            {stale ? <StaleBanner what="ACLs" onReviewAgain={() => reviewLeft(null)} /> : null}
            {failure ? (
              <ChangeFailure error={failure} sentTo="The Kafka cluster" onReviewAgain={() => reviewLeft(null)} />
            ) : null}
            {reviewed ? <Text size="sm">{aclCounts(reviewed)}</Text> : null}
            {reviewed && reviewed.losses.length > 0 ? (
              <Notice tone="warning" title="Access that would be lost">
                <Stack gap="xxs">
                  {reviewed.losses.map((l) => (
                    <Text key={l} size="sm">
                      {l}
                    </Text>
                  ))}
                </Stack>
              </Notice>
            ) : null}
            {reviewed?.notes.map((n) => (
              <Notice key={n} tone="info" title="Note">
                {n}
              </Notice>
            ))}
            <DataTable
              variant="static"
              columnsMenu={false}
              stickyHeader={false}
              label="ACLs to change"
              columns={STAGED_COLUMNS}
              data={staged}
              rowKey={(s) => `${s.change}/${key(s.acl)}`}
              height={{ maxRows: 10 }}
              empty={null}
            />
            {removes
              .filter((a) => a.permission === 'deny')
              .map((a) => (
                <Notice key={key(a)} tone="warning" title="Removing a Deny grants access">
                  {a.principal} may {a.operation.toUpperCase()} on {a.resourceType} {a.name} once this Deny is gone,
                  unless another rule denies it.
                </Notice>
              ))}
            {reviewed &&
            reviewed.access.length > 0 &&
            reviewed.access.every((e) => e.before.join() === e.after.join()) ? (
              <Text size="sm">Effective access is the same before and after this change.</Text>
            ) : null}
            {reviewed && reviewed.access.length > 0 ? (
              <DataTable
                variant="static"
                columnsMenu={false}
                stickyHeader={false}
                label="Effective access before and after"
                storageKey="kafka.acls.review"
                columns={REVIEW_COLUMNS}
                data={reviewed.access}
                rowKey={(e) => `${e.principal}/${e.resourceType}/${e.resource}`}
                height={{ maxRows: 10 }}
                empty={null}
              />
            ) : (
              <Text size="sm">The review lists no change in effective access.</Text>
            )}
          </Stack>
        }
      />
    </Page>
  );
}

interface StagedAcl {
  change: 'Adding' | 'Removing';
  acl: Acl;
}

/** Every staged ACL in full, so a review names the rule and not only what it does to access. */
const STAGED_COLUMNS: Column<StagedAcl>[] = [
  { id: 'change', header: 'Change', accessor: (s) => s.change, kind: 'text', priority: 'essential', wrap: true },
  {
    id: 'access',
    header: 'Access',
    // The verdict and the operation read as one: "Allow DESCRIBE", "Deny WRITE".
    accessor: (s) => `${permissionWord(s.acl)} ${s.acl.operation.toUpperCase()}`,
    kind: 'text',
    priority: 'essential',
    wrap: true,
  },
  {
    id: 'principal',
    header: 'Principal',
    accessor: (s) => s.acl.principal,
    kind: 'text',
    priority: 'essential',
    wrap: true,
  },
  {
    id: 'resource',
    header: 'Resource',
    // The name match is part of what the resource is: "orders (literal)", "orders (prefixed)".
    accessor: (s) => `${s.acl.resourceType} ${s.acl.name} (${s.acl.pattern})`,
    kind: 'text',
    priority: 'essential',
    wrap: true,
  },
  { id: 'host', header: 'Host', accessor: (s) => s.acl.host, kind: 'text', priority: 'essential', wrap: true },
];

/** What a review changes, as counts: the one line every ACL review starts with. */
function aclCounts(review: AclPreview): string {
  const adds = review.added === 1 ? '1 ACL' : `${review.added} ACLs`;
  const removes = review.removed === 1 ? '1 ACL' : `${review.removed} ACLs`;
  return `Adds ${adds} and removes ${removes}.`;
}

const REVIEW_COLUMNS: Column<AclPreview['access'][number]>[] = [
  {
    id: 'principal',
    header: 'Principal',
    accessor: (e) => e.principal,
    kind: 'identifier',
    priority: 'essential',
    wrap: true,
  },
  {
    id: 'resource',
    header: 'Resource',
    accessor: (e) => `${e.resourceType} ${e.resource}`,
    kind: 'identifier',
    priority: 'essential',
    wrap: true,
  },
  {
    id: 'before',
    header: 'Before',
    accessor: (e) => e.before.join(', ') || 'None',
    kind: 'text',
    priority: 'essential',
    wrap: true,
  },
  {
    id: 'after',
    header: 'After',
    accessor: (e) => e.after.join(', ') || 'None',
    kind: 'text',
    priority: 'essential',
    wrap: true,
  },
];
