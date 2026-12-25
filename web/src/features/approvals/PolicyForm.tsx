import { useRef, useState } from 'react';
import {
  Button,
  Checkbox,
  MultiSelect,
  NumberInput,
  SegmentedControl,
  Select,
  Switch,
  Text,
  TextInput,
} from '@mantine/core';
import { useForm } from '@mantine/form';
import { useBlocker, useNavigate } from '@tanstack/react-router';

import { problemSlug } from '../../kernel/approvals/api.ts';
import { ConfirmDialog } from '../../ui/ConfirmDialog.tsx';
import { FieldRow } from '../../ui/FieldRow.tsx';
import { focusFirstInvalid, serverFieldErrors } from '../../ui/formErrors.ts';
import { useRevalidatePairs } from '../../ui/formPairs.ts';
import { heldOf } from '../../ui/held.ts';
import { Notice } from '../../ui/Notice.tsx';
import { notify, type ActionVerb } from '../../ui/notify.ts';
import { Section } from '../../ui/Section.tsx';
import { useServerNow } from '../../kernel/time/time.ts';
import { FormFoot, WithSide } from '../../ui/WithSide.tsx';
import { actionGroups } from './actions.ts';
import {
  useChangePolicy,
  useGatedTypes,
  useTrials,
  type Draft,
  type Places,
  type Policy,
  type PolicyChange,
  type Trait,
} from './api.ts';
import { policyPath } from './columns.tsx';
import { Blocker } from './parts.tsx';
import a11y from '../../ui/a11y.module.css';
import classes from './Policies.module.css';
import { draftOf, KINDS, MAX_NAME, problems, sameDraft, suggestedName } from './policy.ts';
import { PolicySummary } from './PolicySummary.tsx';
import { heldText, isUnknown, periodTitle, saidOf, triedOf, type Tried } from './tried.ts';

const CREATE: ActionVerb = { verb: 'Create', past: 'Created', progressive: 'Creating' };
const SAVE: ActionVerb = { verb: 'Save', past: 'Saved', progressive: 'Saving' };

interface Values {
  by: 'kinds' | 'actions';
  kinds: Trait[];
  actions: string[];
  /** With actions named: only those of these kinds. Only a policy that has it already shows it. */
  only: Trait[];
  environmentIds: string[];
  clusterIds: string[];
  minCount: number | string;
  tolerancePct: number | string;
  wait: number | string;
  /** The seconds in one of the chosen unit. */
  unit: string;
  mfaRequired: boolean;
  name: string;
}

const UNITS = [
  { value: '86400', label: 'Days' },
  { value: '3600', label: 'Hours' },
  { value: '60', label: 'Minutes' },
];
const SECONDS = { value: '1', label: 'Seconds' };

function valuesOf(draft: Draft): Values {
  const named = draft.types.length > 0;
  const unit = [...UNITS, SECONDS].find(({ value }) => draft.ttlSeconds % Number(value) === 0) ?? SECONDS;
  return {
    by: named ? 'actions' : 'kinds',
    kinds: named ? [] : draft.traits,
    actions: draft.types,
    only: named ? draft.traits : [],
    environmentIds: draft.environmentIds,
    clusterIds: draft.clusterIds,
    minCount: draft.minCount,
    tolerancePct: draft.tolerancePct,
    wait: draft.ttlSeconds / Number(unit.value),
    unit: unit.value,
    mfaRequired: draft.mfaRequired,
    name: draft.name,
  };
}

const number = (value: number | string) => (value === '' ? Number.NaN : Number(value));

function draftFrom(values: Values): Draft {
  const named = values.by === 'actions';
  return {
    name: values.name.trim(),
    types: named ? values.actions : [],
    traits: named ? values.only : values.kinds,
    environmentIds: values.environmentIds,
    clusterIds: values.clusterIds,
    minCount: number(values.minCount),
    tolerancePct: number(values.tolerancePct),
    ttlSeconds: number(values.wait) * Number(values.unit),
    mfaRequired: values.mfaRequired,
  };
}

/** Where the form shows a problem of each part of a policy. */
const FIELD: Readonly<Record<keyof Draft, (by: Values['by']) => keyof Values>> = {
  name: () => 'name',
  types: (by) => (by === 'actions' ? 'actions' : 'kinds'),
  traits: (by) => (by === 'actions' ? 'only' : 'kinds'),
  environmentIds: () => 'environmentIds',
  clusterIds: () => 'clusterIds',
  minCount: () => 'minCount',
  tolerancePct: () => 'tolerancePct',
  ttlSeconds: () => 'wait',
  mfaRequired: () => 'mfaRequired',
};

const inForm = (found: Partial<Record<string, string>>, by: Values['by']) =>
  Object.fromEntries(Object.entries(found).map(([field, message]) => [FIELD[field as keyof Draft](by), message]));

function nothingChosen({ by, kinds, actions }: Values): Partial<Record<keyof Values, string>> {
  if (by === 'kinds' && kinds.length === 0) return { kinds: 'Choose at least one kind of change.' };
  if (by === 'actions' && actions.length === 0) return { actions: 'Choose at least one action.' };
  return {};
}

/** Options for what can be chosen, and for what the policy names already although it is gone or cannot be seen. */
function placeOptions(known: { id: string; name: string }[], chosen: string[], nameOf: (id: string) => string) {
  const ids = [...known.map((place) => place.id), ...chosen.filter((id) => !known.some((place) => place.id === id))];
  return ids.map((id) => ({ value: id, label: nameOf(id) }));
}

const holdsNothing = (tried: Tried): Tried => ({
  ...tried,
  held: 0,
  untold: 0,
  days: tried.days.map((day) => ({ ...day, held: 0 })),
  examples: [],
});

/** How many of a kind there were. Where most of a kind cannot be, none there is said in words: 0 would read as none made. */
function KindCount({ tried, inPlace }: Readonly<{ tried: Tried; inPlace: boolean }>) {
  const text = heldText(tried);
  const words = isUnknown(tried) ? text : inPlace && text === '0' ? 'None there' : undefined;
  return <span className={classes.kindCount}>{words ? <span>{words}</span> : text}</span>;
}

/**
 * Writes a policy, new or changed, with what it adds up to beside it. What saving does comes from the server: once
 * there is a policy, the change itself waits for a second person, and that is a normal end of this form.
 */
export function PolicyForm({
  start,
  base,
  newer,
  onReload,
  taken,
  places,
}: Readonly<{
  /** What the form opens with. */
  start: Draft;
  /** The version being changed; none for a new policy. */
  base?: Policy;
  /** A later version than `base`, which somebody else wrote meanwhile. */
  newer?: Policy;
  onReload?: () => void;
  /** The names of the other policies. */
  taken: readonly string[];
  places: Places;
}>) {
  const navigate = useNavigate();
  const types = useGatedTypes();
  const change = useChangePolicy();
  const kindsRef = useRef<HTMLDivElement>(null);
  const leaving = useRef(false);
  // Until somebody writes a name it follows what the policy covers.
  const [named, setNamed] = useState(start.name !== '');

  const complete = (values: Values): Draft => {
    const draft = draftFrom(values);
    return named ? draft : { ...draft, name: suggestedName(draft, places, taken) };
  };
  const form = useForm<Values>({
    initialValues: valuesOf(start),
    validateInputOnBlur: true,
    validate: (values) => {
      const missing = nothingChosen(values);
      const found = problems(complete(values), taken);
      // With nothing chosen there is nothing to call it by either: one message is enough.
      if (Object.keys(missing).length > 0 && !named) delete found.name;
      return { ...inForm(found, values.by), ...missing };
    },
  });
  useRevalidatePairs(form, [['wait', 'unit']]);
  const { values } = form;
  const draft = complete(values);
  const chosen = Object.keys(nothingChosen(values)).length === 0;
  const now = useServerNow(30_000);
  // Each kind alone, and the policy itself: with nothing chosen it would be a rule for everything.
  const alone = KINDS.map((kind) => ({ ...draft, types: [], traits: [kind.value] }));
  const trials = useTrials([...alone, chosen ? draft : alone[0]]).data;
  const own = trials ? triedOf(trials, KINDS.length, draft) : undefined;
  const tried = own && !chosen ? holdsNothing(own) : own;
  const placed = draft.environmentIds.length > 0 || draft.clusterIds.length > 0;
  const wrong = chosen ? Object.values(problems(draft, taken))[0] : 'Choose what to hold first.';
  const asked: PolicyChange = base
    ? { kind: 'update', policyId: base.id, baseVersion: base.version, policy: draft }
    : { kind: 'create', policy: draft };
  const unchanged = sameDraft(draft, base ? draftOf(base) : { ...start, name: named ? start.name : draft.name });

  const blocker = useBlocker({
    shouldBlockFn: () => !unchanged && !leaving.current,
    enableBeforeUnload: () => !unchanged && !leaving.current,
    withResolver: true,
  });
  const leave = (to: string, search?: object) => {
    leaving.current = true;
    void navigate({ to, search } as never);
  };
  const toList = () => leave('/admin', { tab: 'approvals' });
  const back = base ? { to: policyPath(base.id) } : { to: '/admin', search: { tab: 'approvals' } };
  const cancel = () => void navigate(back as never);

  const focusInvalid = (errors: Record<string, unknown>) => {
    // The group of checkboxes is no input of its own, and it is the first field.
    if (errors.kinds) kindsRef.current?.querySelector('input')?.focus();
    else focusFirstInvalid(form.getInputNode)(errors);
  };

  const save = form.onSubmit(() => {
    const action = base ? SAVE : CREATE;
    const subject = `policy "${draft.name}"`;
    change.mutate(asked, {
      onSuccess: (saved) => {
        notify.succeeded({ action, subject });
        if (saved) leave(policyPath(saved.id));
        else toList();
      },
      onError: (error) => {
        if (heldOf(error)) {
          notify.settle(error, {
            action,
            subject,
            cause: error.message,
            next: '',
            onHeld: () => (base ? leave(policyPath(base.id)) : toList()),
          });
          return;
        }
        const refused = inForm(serverFieldErrors(error, Object.keys(FIELD)), values.by);
        if (Object.keys(refused).length === 0) return;
        form.setErrors(refused);
        focusInvalid(refused);
      },
    });
  }, focusInvalid);

  const failed =
    change.error &&
    !heldOf(change.error) &&
    change.error.fieldErrors.length === 0 &&
    problemSlug(change.error) !== 'stale-preview'
      ? change.error
      : null;
  const unread = places.error ? 'These could not be read. Reload the page to choose others.' : undefined;
  const units = start.ttlSeconds % 60 === 0 ? UNITS : [...UNITS, SECONDS];

  return (
    <WithSide
      sideLabel="What this policy would do"
      side={
        <PolicySummary
          tried={tried}
          draft={draft}
          base={base}
          places={places}
          change={wrong ? null : asked}
          wrong={wrong}
          unchanged={base !== undefined && unchanged}
        />
      }
    >
      <form
        noValidate
        onSubmit={save}
        aria-label={base ? `Edit ${base.name}` : 'New policy'}
        className={classes.fields}
      >
        {newer || problemSlug(change.error) === 'stale-preview' ? (
          <Notice
            tone="warning"
            title="Somebody changed this policy"
            action={
              newer && onReload ? (
                <Button variant="default" size="xs" onClick={onReload}>
                  Load version {newer.version}
                </Button>
              ) : undefined
            }
          >
            {newer
              ? `${newer.changedBy} saved version ${newer.version}. Loading it discards what you changed here.`
              : 'Nothing was saved. The newer version is loading.'}
          </Notice>
        ) : null}

        <div className={classes.bands}>
          <Section title="What to hold">
            <div className={classes.band}>
              <div className={classes.kindHead}>
                <SegmentedControl
                  size="xs"
                  aria-label="Hold changes by"
                  data={[
                    { value: 'kinds', label: 'Kinds of change' },
                    { value: 'actions', label: 'Single actions' },
                  ]}
                  value={values.by}
                  onChange={(by) => form.setFieldValue('by', by as Values['by'])}
                />
                {values.by === 'kinds' && trials ? <span>{periodTitle(trials, now)}</span> : null}
              </div>
              {values.by === 'kinds' ? (
                <div ref={kindsRef}>
                  {/* Leaving one box for the next is not leaving the group: it is checked when the form is sent. */}
                  <Checkbox.Group
                    label="Kinds of change"
                    labelProps={{ className: a11y.visuallyHidden }}
                    {...form.getInputProps('kinds')}
                    onBlur={undefined}
                  >
                    <div className={classes.kindRows}>
                      {KINDS.map((kind, i) => {
                        const about = (placed && kind.placed) || kind.about;
                        const count = trials && triedOf(trials, i, draft);
                        return (
                          <div key={kind.value} className={classes.kindRow}>
                            <Checkbox value={kind.value} label={kind.label} description={about} />
                            {count ? <KindCount tried={count} inPlace={about === kind.placed} /> : null}
                          </div>
                        );
                      })}
                    </div>
                  </Checkbox.Group>
                </div>
              ) : (
                <>
                  <FieldRow>
                    <MultiSelect
                      label="Actions"
                      description="Search by what it does, such as purge or offsets."
                      searchable
                      clearable
                      nothingFoundMessage="No action matches"
                      data={actionGroups(types.data ?? [], values.actions)}
                      {...form.getInputProps('actions')}
                      error={
                        form.errors.actions ??
                        (types.isError ? 'The actions could not be read. Reload the page to choose others.' : undefined)
                      }
                    />
                  </FieldRow>
                  {start.types.length > 0 && start.traits.length > 0 ? (
                    <Checkbox.Group
                      label="Only those of these kinds"
                      description="With none chosen, every one of the actions above."
                      {...form.getInputProps('only')}
                    >
                      <div className={classes.kinds}>
                        {KINDS.map((kind) => (
                          <Checkbox key={kind.value} value={kind.value} label={kind.label} />
                        ))}
                      </div>
                    </Checkbox.Group>
                  ) : null}
                </>
              )}
            </div>
          </Section>

          <Section title="Where">
            <div className={classes.band}>
              <FieldRow>
                <MultiSelect
                  label="Environments"
                  description="Empty means every environment."
                  searchable
                  clearable
                  data={placeOptions(places.environments, values.environmentIds, places.environmentName)}
                  {...form.getInputProps('environmentIds')}
                  error={form.errors.environmentIds ?? unread}
                />
                <MultiSelect
                  label="Clusters"
                  description="Empty means every cluster."
                  searchable
                  clearable
                  data={placeOptions(places.clusters, values.clusterIds, places.clusterName)}
                  {...form.getInputProps('clusterIds')}
                  error={form.errors.clusterIds ?? unread}
                />
              </FieldRow>
            </div>
          </Section>

          <Section title="How large">
            <div className={classes.band}>
              <FieldRow>
                <NumberInput
                  label="From this many messages"
                  description="What is not counted in messages is held whatever its size."
                  min={0}
                  allowNegative={false}
                  allowDecimal={false}
                  clampBehavior="none"
                  thousandSeparator=","
                  {...form.getInputProps('minCount')}
                />
                <NumberInput
                  label="May affect more than approved"
                  description="For a queue that fills while the request waits."
                  min={0}
                  max={1000}
                  allowNegative={false}
                  allowDecimal={false}
                  clampBehavior="none"
                  suffix="%"
                  {...form.getInputProps('tolerancePct')}
                />
              </FieldRow>
            </div>
          </Section>

          <Section title="Approval">
            <div className={classes.band}>
              <FieldRow>
                <NumberInput
                  label="Waits at most"
                  description="Then the request expires. Up to 30 days."
                  min={1}
                  allowNegative={false}
                  allowDecimal={false}
                  clampBehavior="none"
                  {...form.getInputProps('wait')}
                />
                <Select label="Unit" allowDeselect={false} data={units} {...form.getInputProps('unit')} />
              </FieldRow>
              <Switch
                label="Approving needs a second factor"
                description="Only somebody who signed in with one can approve."
                {...form.getInputProps('mfaRequired', { type: 'checkbox' })}
              />
            </div>
          </Section>

          <Section title="Name">
            <div className={classes.band}>
              <FieldRow>
                <TextInput
                  aria-label="Name"
                  description="Approvers see it on each request."
                  maxLength={MAX_NAME}
                  {...form.getInputProps('name')}
                  value={named ? values.name : draft.name}
                  onChange={(event) => {
                    setNamed(true);
                    form.setFieldValue('name', event.currentTarget.value);
                  }}
                />
              </FieldRow>
            </div>
          </Section>
        </div>

        <FormFoot notice={failed ? <Blocker error={failed} onRetry={() => change.reset()} /> : null}>
          <Button
            type="submit"
            loading={change.isPending}
            disabled={base !== undefined && unchanged}
            aria-describedby={base && unchanged ? 'policy-unchanged' : undefined}
          >
            {base ? 'Save policy' : 'Create policy'}
          </Button>
          <Button variant="default" disabled={change.isPending} onClick={cancel}>
            Cancel
          </Button>
          {tried && chosen ? <span className={classes.footTried}>{saidOf(tried, now).said}</span> : null}
          {base && unchanged ? (
            <Text id="policy-unchanged" size="sm" c="dimmed">
              Nothing is changed yet.
            </Text>
          ) : null}
        </FormFoot>
      </form>

      <ConfirmDialog
        opened={blocker.status === 'blocked'}
        onClose={() => blocker.reset?.()}
        title="Discard changes?"
        consequence="This policy is not saved. Leaving loses what you wrote."
        confirmLabel="Discard and leave"
        dismissLabel="Stay"
        onConfirm={() => blocker.proceed?.()}
      />
    </WithSide>
  );
}
