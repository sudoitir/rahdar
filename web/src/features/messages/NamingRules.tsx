import { useState, type ReactNode, type Ref } from 'react';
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
import { heldOf } from '../../ui/held.ts';
import { Rows } from '../../ui/ListRows.tsx';
import { LoadingState } from '../../ui/LoadingState.tsx';
import { notify } from '../../ui/notify.ts';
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
import { DisclosureSection } from './DisclosureSection.tsx';
import { ManageGate } from './ManageGate.tsx';
import { namingRuleProblem } from './namingRuleGrammar.ts';
import classes from './NamingRules.module.css';
import { formatNumber } from '../../ui/number.ts';

const ADD = { verb: 'Add', past: 'Added', progressive: 'Adding' } as const;
const REMOVE = { verb: 'Remove', past: 'Removed', progressive: 'Removing' } as const;
const SWITCH_ON = { verb: 'Switch on', past: 'Switched on', progressive: 'Switching on' } as const;
const SWITCH_OFF = { verb: 'Switch off', past: 'Switched off', progressive: 'Switching off' } as const;

/** How long the pattern rests before the preview asks the server. */
const PREVIEW_DELAY_MS = 300;

const rowKey = (r: DeadLetterRule) => r.id;

const matchesWords = (n: number | null | undefined) =>
  n == null ? 'Not known' : `${formatNumber(n)} ${n === 1 ? 'topic' : 'topics'}`;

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
  // Switching a rule on only adds rows. Switching off one that lists topics (or may: its matches are not known) takes
  // them off the page, so it says how many first; one that matches nothing just goes off.
  const [confirmingOff, setConfirmingOff] = useState(false);
  const request = (enabled: boolean) => {
    if (!enabled && rule.matches !== 0) setConfirmingOff(true);
    else toggle(enabled);
  };
  return (
    <>
      <ManageGate verdict={gate} what={`switching rule ${rule.pattern}`}>
        <Switch
          size="sm"
          aria-label={`Use rule ${rule.pattern}`}
          aria-busy={change.isPending || undefined}
          checked={rule.enabled}
          disabled={change.isPending || gate.kind === 'blocked'}
          onChange={(event) => request(event.currentTarget.checked)}
        />
      </ManageGate>
      <ConfirmDialog
        opened={confirmingOff}
        onClose={() => setConfirmingOff(false)}
        title={`Switch off rule ${rule.pattern}?`}
        consequence={
          <>
            {rule.matches == null
              ? 'The topics it matches stop being listed as dead-letter topics'
              : `The ${matchesWords(rule.matches)} it matches stop${rule.matches === 1 ? 's' : ''} being listed as ${rule.matches === 1 ? 'a dead-letter topic' : 'dead-letter topics'}`}
            {rule.matches === 1
              ? ', unless the broker, another rule or a mapping names it. The topic and its records are not touched, and switching the rule on again lists it again.'
              : ', unless the broker, another rule or a mapping names them. The topics and their records are not touched, and switching the rule on again lists them again.'}
          </>
        }
        confirmLabel="Switch off"
        pending={change.isPending}
        onConfirm={() => {
          toggle(false);
          setConfirmingOff(false);
        }}
      />
    </>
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
          <ManageGate verdict={gate} what={`removing rule ${r.pattern}`}>
            <ActionIcon
              variant="subtle"
              size="sm"
              aria-label={`Remove rule ${r.pattern}`}
              disabled={gate.kind === 'blocked'}
              onClick={() => onRemove(r)}
            >
              <IconTrash size="1rem" aria-hidden />
            </ActionIcon>
          </ManageGate>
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

  // The live region says only what changed (how many match); the names follow outside it, so a screen reader is told
  // the count on each pause in typing, not twenty names again.
  let status: ReactNode = null;
  let list: ReactNode = null;
  if (ready) {
    if (!topicNamesListed) {
      status = "Rahdar has not listed this cluster's topics yet, so it cannot show matches.";
    } else if (preview.isPending) {
      status = <LoadingState label="Looking for matching topics" blockSize="4.5rem" />;
    } else if (preview.isError) {
      status = <ErrorState error={preview.error} variant="inline" onRetry={() => void preview.refetch()} />;
    } else if (preview.data.total === 0) {
      status = 'No topic on this cluster matches it yet.';
    } else {
      const { matches, total } = preview.data;
      const cut = total > matches.length;
      status = cut
        ? `Matches ${formatNumber(total)} topics. The first ${formatNumber(matches.length)}, by name:`
        : `Matches ${formatNumber(total)} ${total === 1 ? 'topic' : 'topics'}:`;
      list = (
        // Eight lines tall at most, then it scrolls in place: the form and the table above stay where they are.
        <section className={classes.matches} tabIndex={0} aria-label="Matching topics, scrollable">
          <Rows label="Matching topics">
            {matches.map((m) => (
              <li key={m.topic} className={classes.match}>
                <Text size="sm" component="span">
                  {matchLine(m)}
                </Text>
              </li>
            ))}
          </Rows>
        </section>
      );
    }
  }
  return (
    <Stack gap="xs">
      <div aria-live="polite">
        {status ? (
          <Stack gap="xxs">
            <Text size="sm" fw="medium">
              Topics this rule matches
            </Text>
            {typeof status === 'string' ? <Text size="sm">{status}</Text> : status}
          </Stack>
        ) : null}
      </div>
      {list}
    </Stack>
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
    add.isError &&
    !heldOf(add.error) &&
    !(add.error instanceof ApiError && add.error.fieldErrors.some((f) => f.field === 'pattern'));

  const submit = form.onSubmit(
    (values) => {
      const pattern = values.pattern.trim();
      add.mutate(pattern, {
        onSuccess: () => {
          notify.succeeded({ action: ADD, subject: `rule ${pattern}` });
          form.reset();
        },
        onError: (error) => {
          if (heldOf(error)) {
            notify.settle(error, {
              action: ADD,
              subject: `rule ${pattern}`,
              cause: error.message,
              next: '',
              onHeld: form.reset,
            });
            return;
          }
          form.setErrors(serverFieldErrors(error, ['pattern']));
        },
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
          <ManageGate verdict={gate} what="adding a naming rule">
            <Button type="submit" size="xs" loading={add.isPending} disabled={gate.kind === 'blocked'}>
              Add rule
            </Button>
          </ManageGate>
        </FieldRow>
        {unplaced ? <ErrorState error={add.error} variant="inline" next="Nothing was added." /> : null}
        <Preview clusterId={clusterId} pattern={form.values.pattern.trim()} topicNamesListed={topicNamesListed} />
      </Stack>
    </form>
  );
}

const DESCRIPTION =
  "Rahdar lists a topic whose name matches an enabled rule and checks a few of its newest records for headers that name the original topic. {origin} stands for the original topic's name, {group} for a consumer group's.";

/** What the closed section says: how many rules are on, and how many topics they list between them. */
function rulesSummary(rules: DeadLetterRule[] | undefined): string | null {
  if (!rules) return null;
  const on = rules.filter((r) => r.enabled);
  const counts = on.map((r) => r.matches);
  const words = `${formatNumber(on.length)} of ${formatNumber(rules.length)} on`;
  if (counts.some((n) => n == null)) return `${words}, matches not known yet`;
  const matched = counts.reduce<number>((sum, n) => sum + (n ?? 0), 0);
  return `${words}, matching ${matchesWords(matched)}`;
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
  open,
  onOpenChange,
}: Readonly<{
  clusterId: string;
  sectionRef?: Ref<HTMLElement>;
  topicNamesListed?: boolean;
  /** With `onOpenChange`, the section is a disclosure the page opens and closes; without, it is always open. */
  open?: boolean;
  onOpenChange?: (open: boolean) => void;
}>) {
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

  const body = (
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
  );

  return (
    <div id="naming-rules">
      {onOpenChange ? (
        <DisclosureSection
          title="Naming rules"
          summary={rulesSummary(rules.data)}
          description={DESCRIPTION}
          open={open ?? false}
          onOpenChange={onOpenChange}
          sectionRef={sectionRef}
        >
          {body}
        </DisclosureSection>
      ) : (
        <Section title="Naming rules" variant="card" ref={sectionRef} description={DESCRIPTION}>
          {body}
        </Section>
      )}
      <ConfirmDialog
        opened={removing !== null}
        onClose={() => setRemoving(null)}
        title={`Remove rule ${removing?.pattern ?? ''}?`}
        consequence={
          removing ? (
            <>
              The {removing.matches == null ? '' : `${formatNumber(removing.matches)} `}topics it matches stop being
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
