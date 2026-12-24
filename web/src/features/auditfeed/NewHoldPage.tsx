import { useRef } from 'react';
import { Autocomplete, Button, Select, Text, Textarea, TextInput } from '@mantine/core';
import { DateInput } from '@mantine/dates';
import { useForm } from '@mantine/form';
import { useDebouncedValue } from '@mantine/hooks';
import { useBlocker, useNavigate, useSearch } from '@tanstack/react-router';

import { problemSlug } from '../../kernel/approvals/api.ts';
import { useCan } from '../../kernel/auth/useCan.ts';
import { AdminPage } from '../../kernel/shell/AdminPage.tsx';
import { displayZone, useDisplayZone } from '../../kernel/time/timezone.ts';
import { ConfirmDialog } from '../../ui/ConfirmDialog.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { FieldRow } from '../../ui/FieldRow.tsx';
import { focusFirstInvalid } from '../../ui/formErrors.ts';
import { useRevalidatePairs } from '../../ui/formPairs.ts';
import { LoadingState } from '../../ui/LoadingState.tsx';
import { Notice } from '../../ui/Notice.tsx';
import { notify, type ActionVerb } from '../../ui/notify.ts';
import { Section } from '../../ui/Section.tsx';
import { FieldGroups, FormFoot, WithSide } from '../../ui/WithSide.tsx';
import { useClusters } from '../clusters/index.ts';
import { useUsers } from '../security/index.ts';
import { HOLD, holdPath, useCovers, usePlaceHold, type HoldRecords } from './api.ts';
import classes from './Holds.module.css';
import { dayEnd, dayOf, dayStart, exactText, records, sentence, shortReason, type HoldSearch } from './holds.ts';
import { MonthBars } from './MonthBars.tsx';
import { NotAllowed } from './parts.tsx';

const PLACE: ActionVerb = { verb: 'Place', past: 'Placed', progressive: 'Placing' };

interface Values {
  reason: string;
  /** Days in the display zone; the first and the last are both held whole. */
  from: string | null;
  to: string | null;
  clusterId: string | null;
  username: string;
  action: string;
  targetType: string;
  targetName: string;
}

/** What the form opens with. Times are widened to whole days: a hold may keep more than was asked, never less. */
const valuesOf = (search: HoldSearch): Values => ({
  reason: '',
  from: search.from ? dayOf(search.from) : null,
  to: search.to ? dayOf(search.to) : null,
  clusterId: search.clusterId ?? null,
  username: search.user ?? '',
  action: search.action ?? '',
  targetType: search.targetType ?? '',
  targetName: search.targetName ?? '',
});

/** Only what is set. The name of a target is taken with its spaces, as it was recorded. */
function recordsOf(values: Values): HoldRecords {
  const set: HoldRecords = {};
  if (values.from) set.from = dayStart(values.from);
  if (values.to) set.to = dayEnd(values.to);
  if (values.clusterId) set.clusterId = values.clusterId;
  if (values.username.trim()) set.username = values.username.trim();
  if (values.action.trim()) set.action = values.action.trim();
  if (values.targetType.trim()) set.targetType = values.targetType.trim();
  if (values.targetName) set.targetName = values.targetName;
  return set;
}

const nothingSet = (values: Values) => Object.keys(recordsOf(values)).length === 0;
const backwards = ({ from, to }: Values) => from !== null && to !== null && to < from;

/** Counting is dear for the server, and one person has one count at a time, so it waits for a pause in the typing. */
const SETTLE_MS = 800;

/** How many records the hold keeps as it is written, and of which months. */
function Covers({ values }: Readonly<{ values: Values }>) {
  const asked = nothingSet(values) || backwards(values) ? '' : JSON.stringify(recordsOf(values));
  const [settled] = useDebouncedValue(asked, SETTLE_MS);
  // Typing on gives up the count that runs: nobody waits for it.
  const found = useCovers(settled && settled === asked ? (JSON.parse(settled) as HoldRecords) : null);
  if (asked === '') {
    return (
      <Text size="sm">
        {backwards(values) ? 'The last day is before the first.' : 'Choose which records to see how many.'}
      </Text>
    );
  }
  const exact = JSON.parse(asked) as HoldRecords;
  const upcoming = exact.to ? null : <Text size="sm">Matching records still to come are kept too.</Text>;
  const range = exact.from || exact.to ? <Text className={classes.exact}>{exactText(exact)}</Text> : null;
  if (found.isError) {
    return (
      <>
        <Text size="sm">How many records it keeps is not known. It can be placed all the same.</Text>
        <ErrorState variant="inline" error={found.error} onRetry={() => void found.refetch()} />
        {range}
      </>
    );
  }
  if (found.isPending || settled !== asked) {
    return (
      <>
        <Text className={classes.count}>Counting…</Text>
        {range}
      </>
    );
  }
  const { rows, atLeast, months } = found.data;
  if (rows === 0 && atLeast) {
    return (
      <>
        <Text className={classes.count}>Number not known</Text>
        <Text size="sm">They could not be counted in time. The hold can be placed all the same.</Text>
        {upcoming}
        {range}
      </>
    );
  }
  return (
    <>
      <Text className={classes.count}>{rows === 0 ? 'No record yet' : sentence(records(rows, atLeast))}</Text>
      {rows === 0 ? <Text size="sm">Names must be exactly as the audit log writes them.</Text> : null}
      {atLeast ? <Text size="sm">Not every record could be counted, so there may be more.</Text> : null}
      <MonthBars label="Records it would keep by month" months={months} />
      {upcoming}
      {range}
    </>
  );
}

const REFUSED: Readonly<Record<string, string>> = {
  'legal-hold-limit': 'There are as many holds as there can be',
  'legal-hold-releases-differ': 'The upgrade is not finished',
  'legal-hold-busy': 'Old records are being deleted',
};

function HoldForm({ search }: Readonly<{ search: HoldSearch }>) {
  useDisplayZone();
  const navigate = useNavigate();
  const place = usePlaceHold();
  const clusters = useClusters();
  const { can } = useCan();
  const users = useUsers(can('user:admin'));
  const leaving = useRef(false);
  const form = useForm<Values>({
    initialValues: valuesOf(search),
    validateInputOnBlur: true,
    validate: {
      reason: (reason) => (reason.trim() ? null : 'Say why, such as the name of the case.'),
      to: (_, values) => (backwards(values) ? 'Choose the first day or a later one.' : null),
    },
  });
  useRevalidatePairs(form, [['from', 'to']]);
  const { values } = form;
  const unchanged = !form.isDirty();
  const known = clusters.data ?? [];
  const clusterOptions = known.map(({ id, name }) => ({ value: id, label: name }));
  if (values.clusterId && !known.some(({ id }) => id === values.clusterId)) {
    clusterOptions.push({ value: values.clusterId, label: `Unknown cluster ${values.clusterId.slice(-6)}` });
  }

  const blocker = useBlocker({
    shouldBlockFn: () => !unchanged && !leaving.current,
    enableBeforeUnload: () => !unchanged && !leaving.current,
    withResolver: true,
  });
  const leave = (to: string, next?: object) => {
    leaving.current = true;
    void navigate({ to, search: next } as never);
  };

  const submit = form.onSubmit((given) => {
    if (nothingSet(given)) {
      form.setFieldError('from', 'Choose at least one: a time, cluster, person, action or target.');
      form.getInputNode('from')?.focus();
      return;
    }
    const reason = given.reason.trim();
    place.mutate(
      { reason, records: recordsOf(given) },
      {
        onSuccess: ({ hold }) => {
          notify.succeeded({ action: PLACE, subject: `the legal hold "${shortReason(reason, 50)}"` });
          leave(holdPath(hold.id));
        },
      },
    );
  }, focusFirstInvalid(form.getInputNode));

  const refused = REFUSED[problemSlug(place.error) ?? ''];
  return (
    <WithSide
      sideLabel="What it keeps"
      side={
        <Section title="It keeps">
          <output className={classes.covers}>
            <Covers values={values} />
          </output>
        </Section>
      }
    >
      <form noValidate onSubmit={submit} aria-label="New legal hold" className={classes.fields}>
        <FieldGroups>
          <Section title="The case">
            <Textarea
              label="Why"
              description="Name the case. Whoever may release holds reads it."
              autosize
              minRows={3}
              maxLength={1000}
              {...form.getInputProps('reason')}
            />
          </Section>
          <Section title="Days" description={`Whole days, in ${displayZone()}.`}>
            <FieldRow>
              <DateInput
                label="First day"
                description="Empty means from the first record."
                valueFormat="YYYY-MM-DD"
                placeholder="YYYY-MM-DD"
                clearable
                clearButtonProps={{ 'aria-label': 'Clear the first day' }}
                {...form.getInputProps('from')}
              />
              <DateInput
                label="Last day"
                description="Empty also keeps records to come."
                valueFormat="YYYY-MM-DD"
                placeholder="YYYY-MM-DD"
                clearable
                clearButtonProps={{ 'aria-label': 'Clear the last day' }}
                {...form.getInputProps('to')}
              />
            </FieldRow>
          </Section>
          <Section title="Where and who">
            <FieldRow>
              <Select
                label="Cluster"
                description="Empty means all, and the installation."
                placeholder="Any cluster"
                searchable
                clearable
                data={clusterOptions}
                {...form.getInputProps('clusterId')}
              />
              <Autocomplete
                label="Person"
                description="Also what they did with an API token."
                placeholder="Anybody"
                data={(users.data ?? []).map(({ username }) => username)}
                {...form.getInputProps('username')}
              />
            </FieldRow>
          </Section>
          <Section title="What was done">
            <TextInput
              label="Action"
              description="As the audit log writes it."
              placeholder="Any action"
              {...form.getInputProps('action')}
            />
            <FieldRow>
              <TextInput
                label="Kind of target"
                description="As recorded, such as QUEUE."
                placeholder="Any kind"
                {...form.getInputProps('targetType')}
              />
              <TextInput
                label="Name of target"
                description="Exactly as recorded."
                placeholder="Any name"
                {...form.getInputProps('targetName')}
              />
            </FieldRow>
          </Section>
        </FieldGroups>
        <FormFoot
          notice={
            place.error ? (
              refused ? (
                <Notice tone="warning" title={refused}>
                  {place.error.message}
                </Notice>
              ) : (
                <ErrorState variant="inline" error={place.error} />
              )
            ) : null
          }
        >
          <Button type="submit" loading={place.isPending}>
            Place hold
          </Button>
          <Button
            variant="default"
            onClick={() => void navigate({ to: '/admin', search: { tab: 'legal-holds' } } as never)}
          >
            Cancel
          </Button>
        </FormFoot>
      </form>
      <ConfirmDialog
        opened={blocker.status === 'blocked'}
        onClose={() => blocker.reset?.()}
        title="Leave without placing the hold?"
        consequence="Nothing is held, and what you wrote is lost."
        dismissLabel="Stay"
        confirmLabel="Leave"
        onConfirm={() => blocker.proceed?.()}
      />
    </WithSide>
  );
}

/** Places a hold, with what it would keep counted beside the form as it is written. */
export function NewHoldPage() {
  const search = useSearch({ strict: false }) as HoldSearch;
  const { can, loading } = useCan();
  let body = <HoldForm search={search} />;
  if (loading) body = <LoadingState label="Loading the form" blockSize="32rem" />;
  else if (!can(HOLD)) body = <NotAllowed />;
  return (
    <AdminPage section="legal-holds" title="Place a hold">
      {body}
    </AdminPage>
  );
}
