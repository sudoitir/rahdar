import { useState, type Ref } from 'react';
import { ActionIcon, Button, Stack, Switch, Text, TextInput } from '@mantine/core';
import { useDebouncedValue } from '@mantine/hooks';
import { useForm } from '@mantine/form';
import { IconTrash } from '@tabler/icons-react';

import { ApiError } from '../../kernel/api/request.ts';
import { useCan } from '../../kernel/auth/useCan.ts';
import { ConfirmDialog } from '../../ui/ConfirmDialog.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { FieldRow } from '../../ui/FieldRow.tsx';
import { serverFieldErrors } from '../../ui/formErrors.ts';
import { Rows } from '../../ui/ListRows.tsx';
import { LoadingState } from '../../ui/LoadingState.tsx';
import { notify } from '../../ui/notify.ts';
import { PermissionGate } from '../../ui/PermissionGate.tsx';
import { permissionGate, type GateVerdict } from '../../ui/permissionGate.ts';
import { Section } from '../../ui/Section.tsx';
import { DataTable, type Column } from '../../ui/table/index.ts';
import { nameOf } from '../../kernel/api/resourceId.ts';
import {
  useAddDeadLetterRule,
  useDeadLetterRulePreview,
  useDeadLetterRules,
  useRemoveDeadLetterRule,
  useSwitchDeadLetterRule,
  type DeadLetterRule,
  type DeadLetterRuleMatch,
} from './api.ts';
import { namingRuleProblem } from './namingRuleGrammar.ts';

const ADD = { verb: 'Add', past: 'Added', progressive: 'Adding' } as const;
const REMOVE = { verb: 'Remove', past: 'Removed', progressive: 'Removing' } as const;
const SWITCH_ON = { verb: 'Switch on', past: 'Switched on', progressive: 'Switching on' } as const;
const SWITCH_OFF = { verb: 'Switch off', past: 'Switched off', progressive: 'Switching off' } as const;

/** How long the pattern rests before the preview asks the server. */
const PREVIEW_DELAY_MS = 300;

const rowKey = (r: DeadLetterRule) => r.id;

const matchesWords = (n: number | null | undefined) =>
  n == null ? 'Not known' : `${n.toLocaleString()} ${n === 1 ? 'topic' : 'topics'}`;

/** A rule's switch shows the server's state, never an optimistic one, and is busy while its change is in flight. */
function RuleSwitch({
  clusterId,
  rule,
  gate,
}: Readonly<{ clusterId: string; rule: DeadLetterRule; gate: GateVerdict }>) {
  const change = useSwitchDeadLetterRule(clusterId);
  const toggle = (enabled: boolean) => {
    const action = enabled ? SWITCH_ON : SWITCH_OFF;
    const subject = `rule ${rule.pattern}`;
    const pendingId = notify.pending({ action, subject });
    change.mutate(
      { ruleId: rule.id, enabled },
      {
        onSuccess: () => notify.succeeded({ action, subject, pendingId }),
        onError: (error) =>
          notify.settle(error, {
            action,
            subject,
            pendingId,
            cause: error.message,
            next: 'The rule is as shown; try again.',
          }),
      },
    );
  };
  return (
    <PermissionGate verdict={gate} what={`switching rule ${rule.pattern}`}>
      <Switch
        size="sm"
        aria-label={`Use rule ${rule.pattern}`}
        aria-busy={change.isPending || undefined}
        checked={rule.enabled}
        disabled={change.isPending || gate.kind === 'blocked'}
        onChange={(event) => toggle(event.currentTarget.checked)}
      />
    </PermissionGate>
  );
}

function ruleColumns(
  clusterId: string,
  gate: GateVerdict,
  onRemove: (rule: DeadLetterRule) => void,
): Column<DeadLetterRule>[] {
  return [
    { id: 'pattern', header: 'Rule', accessor: (r) => r.pattern, kind: 'identifier', priority: 'essential' },
    {
      id: 'convention',
      header: 'Comes from',
      accessor: (r) => (r.builtin ? (r.convention ?? 'Built in') : `Added by ${r.createdBy ?? 'an operator'}`),
      kind: 'text',
      priority: 'low',
    },
    {
      id: 'matches',
      header: 'Matches',
      description: 'The topics you may read that this rule names, first matching rule first',
      accessor: (r) => matchesWords(r.matches),
      kind: 'number',
      priority: 'high',
    },
    {
      id: 'enabled',
      header: 'On',
      accessor: (r) => (r.enabled ? 'On' : 'Off'),
      cell: (r) => <RuleSwitch clusterId={clusterId} rule={r} gate={gate} />,
      kind: 'status',
      min: 12,
      priority: 'essential',
    },
    {
      id: 'remove',
      header: 'Actions',
      accessor: (r) => (r.builtin ? 'Built in' : 'Remove'),
      cell: (r) =>
        r.builtin ? (
          <Text size="sm" component="span">
            Built in
          </Text>
        ) : (
          <PermissionGate verdict={gate} what={`removing rule ${r.pattern}`}>
            <ActionIcon
              variant="subtle"
              size={24}
              aria-label={`Remove rule ${r.pattern}`}
              disabled={gate.kind === 'blocked'}
              onClick={() => onRemove(r)}
            >
              <IconTrash size="1rem" aria-hidden />
            </ActionIcon>
          </PermissionGate>
        ),
      kind: 'status',
      min: 12,
      priority: 'essential',
    },
  ];
}

/** One matched topic: its name, the origin it reads, and how it is shown already. */
function matchLine(m: DeadLetterRuleMatch): string {
  const base = m.origin ? `${m.name} for ${nameOf(m.origin)}` : `${m.name}, origin unknown`;
  if (m.listedAs === 'excluded') return `${base} (excluded)`;
  return m.listedAs ? `${base} (already listed)` : base;
}

/** The topics a pattern would match, as the server counts them, under the field while the operator types. */
function Preview({
  clusterId,
  pattern,
  topicNamesListed,
}: Readonly<{ clusterId: string; pattern: string; topicNamesListed: boolean }>) {
  const [rested] = useDebouncedValue(pattern, PREVIEW_DELAY_MS);
  const ready = rested !== '' && rested === pattern && namingRuleProblem(rested) === null;
  const preview = useDeadLetterRulePreview(clusterId, rested, ready && topicNamesListed);

  let body = null;
  if (ready) {
    if (!topicNamesListed) {
      body = "Rahdar has not listed this cluster's topics yet, so it cannot show matches.";
    } else if (preview.isPending) {
      body = <LoadingState label="Looking for matching topics" blockSize="4.5rem" />;
    } else if (preview.isError) {
      body = <ErrorState error={preview.error} variant="inline" onRetry={() => void preview.refetch()} />;
    } else if (preview.data.total === 0) {
      body = 'No topic on this cluster matches it yet.';
    } else {
      const { matches, total } = preview.data;
      body = (
        <Stack gap="xs">
          <Text size="sm">
            Matches {total.toLocaleString()} {total === 1 ? 'topic' : 'topics'}:
          </Text>
          <Rows label="Matching topics">
            {matches.map((m) => (
              <li key={m.topic}>
                <Text size="sm" component="span">
                  {matchLine(m)}
                </Text>
              </li>
            ))}
          </Rows>
          {total > matches.length ? <Text size="sm">and {(total - matches.length).toLocaleString()} more</Text> : null}
        </Stack>
      );
    }
  }
  return (
    <div aria-live="polite">
      {body ? (
        <Stack gap="xs">
          <Text size="sm" fw={500}>
            Topics this rule matches
          </Text>
          {typeof body === 'string' ? <Text size="sm">{body}</Text> : body}
        </Stack>
      ) : null}
    </div>
  );
}

function AddRule({
  clusterId,
  gate,
  topicNamesListed,
}: Readonly<{ clusterId: string; gate: GateVerdict; topicNamesListed: boolean }>) {
  const add = useAddDeadLetterRule(clusterId);
  const form = useForm({
    initialValues: { pattern: '' },
    validateInputOnBlur: true,
    validate: { pattern: (v) => namingRuleProblem(v.trim()) },
  });
  const unplaced =
    add.isError && !(add.error instanceof ApiError && add.error.fieldErrors.some((f) => f.field === 'pattern'));

  const submit = form.onSubmit(
    (values) => {
      const pattern = values.pattern.trim();
      add.mutate(pattern, {
        onSuccess: () => {
          notify.succeeded({ action: ADD, subject: `rule ${pattern}` });
          form.reset();
        },
        onError: (error) => form.setErrors(serverFieldErrors(error, ['pattern'])),
      });
    },
    () => form.getInputNode('pattern')?.focus(),
  );

  return (
    <form noValidate onSubmit={submit} aria-label="Add a naming rule">
      <Stack gap="sm">
        <FieldRow>
          <TextInput
            label="Pattern"
            description="Use {origin} once and {group} at most once, with letters, digits, dots, hyphens and underscores."
            placeholder="{origin}.failed"
            {...form.getInputProps('pattern')}
          />
          <PermissionGate verdict={gate} what="adding a naming rule">
            <Button type="submit" size="xs" loading={add.isPending} disabled={gate.kind === 'blocked'}>
              Add rule
            </Button>
          </PermissionGate>
        </FieldRow>
        {unplaced ? <ErrorState error={add.error} variant="inline" next="Nothing was added." /> : null}
        <Preview clusterId={clusterId} pattern={form.values.pattern.trim()} topicNamesListed={topicNamesListed} />
      </Stack>
    </form>
  );
}

/**
 * The cluster's naming rules (ADR-0273): the built-ins, which can be switched off, and the rules an operator added.
 * A rule that matches a topic's name lists it as a dead-letter topic until the topic is excluded or mapped. The add
 * form previews the topics a pattern would match before anything is saved.
 */
export function NamingRules({
  clusterId,
  sectionRef,
  topicNamesListed = true,
}: Readonly<{ clusterId: string; sectionRef?: Ref<HTMLElement>; topicNamesListed?: boolean }>) {
  const { canAnywhere, loading } = useCan();
  const rules = useDeadLetterRules(clusterId);
  const remove = useRemoveDeadLetterRule(clusterId);
  const [removing, setRemoving] = useState<DeadLetterRule | null>(null);
  const gate = permissionGate(canAnywhere('dead-letter:manage', clusterId), 'Manage dead letters', { loading });
  const columns = ruleColumns(clusterId, gate, setRemoving);

  const confirmRemove = () => {
    if (!removing || remove.isPending) return;
    const subject = `rule ${removing.pattern}`;
    const pendingId = notify.pending({ action: REMOVE, subject });
    remove.mutate(removing.id, {
      onSuccess: () => notify.succeeded({ action: REMOVE, subject, pendingId }),
      onError: (error) =>
        notify.settle(error, {
          action: REMOVE,
          subject,
          pendingId,
          cause: error.message,
          next: 'The rule is still in the list; nothing changed.',
        }),
      onSettled: () => setRemoving(null),
    });
  };

  return (
    <div id="naming-rules">
      <Section
        title="Naming rules"
        variant="card"
        ref={sectionRef}
        description="Rahdar lists a topic whose name matches an enabled rule and checks a few of its newest records for headers that name the original topic. {origin} stands for the original topic's name, {group} for a consumer group's."
      >
        <Stack gap="md">
          <DataTable
            variant="static"
            label="Naming rules"
            columns={columns}
            data={rules.data ?? []}
            rowKey={rowKey}
            loading={rules.isPending}
            error={
              rules.isError ? (
                <ErrorState error={rules.error} variant="inline" onRetry={() => void rules.refetch()} />
              ) : undefined
            }
            empty={null}
          />
          <AddRule clusterId={clusterId} gate={gate} topicNamesListed={topicNamesListed} />
        </Stack>
      </Section>
      <ConfirmDialog
        opened={removing !== null}
        onClose={() => setRemoving(null)}
        title={`Remove rule ${removing?.pattern ?? ''}?`}
        consequence={
          removing ? (
            <>
              The {removing.matches == null ? '' : `${removing.matches.toLocaleString()} `}topics it matches stop being
              listed unless the broker, another rule or a mapping names them. The topics are not touched.
            </>
          ) : null
        }
        confirmLabel="Remove rule"
        pending={remove.isPending}
        onConfirm={confirmRemove}
      />
    </div>
  );
}
