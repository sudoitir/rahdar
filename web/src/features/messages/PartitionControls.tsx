import { useEffect, type ReactNode } from 'react';
import { Button, NumberInput, Select, TextInput } from '@mantine/core';
import { useForm } from '@mantine/form';

import { timesInWords } from '../../kernel/time/time.ts';
import { focusFirstInvalid } from '../../ui/formErrors.ts';
import { Notice } from '../../ui/Notice.tsx';
import type { MessagePageView } from './api.ts';
import classes from './MessagesView.module.css';
import { BROWSE_FROM, startProblem, type BrowseFrom, type PartitionBrowse } from './partitionBrowse.ts';

interface Fields {
  /** All partitions, or one partition named below. A stream never shows this choice. */
  scope: 'all' | 'one';
  partition: number | string;
  from: BrowseFrom;
  value: string;
}

const SCOPE = [
  { value: 'all', label: 'All partitions' },
  { value: 'one', label: 'One partition' },
];

/** What is wrong with a focused partition, or null when the browse is not asking for one. */
function partitionProblem(
  scope: Fields['scope'],
  partitions: number | undefined,
  value: number | string,
): string | null {
  if (scope === 'all' || partitions === 1) return null;
  const number = Number(value);
  if (Number.isInteger(number) && number >= 0) return null;
  return 'Enter a partition number, from 0.';
}

/** The partition a browse focuses, or null when it reads every partition. One partition is always 0. */
function chosenPartition(
  partitions: number | undefined,
  scope: Fields['scope'],
  value: number | string,
): number | null {
  if (partitions !== 1 && scope !== 'one') return null;
  if (partitions === 1) return 0;
  return Number(value);
}

const fieldsOf = (browse: Pick<PartitionBrowse, 'partition' | 'from' | 'value'>): Fields => ({
  scope: browse.partition == null ? 'all' : 'one',
  partition: browse.partition ?? 0,
  from: browse.from,
  value: browse.value ?? '',
});

/**
 * Where to read a partitioned log. The default is every partition. One partition can be focused. The start is the
 * earliest record, the latest, an offset or a time. The address holds the browse: Browse writes it, and
 * the fields follow it when it changes under them.
 */
export function PartitionControls({
  browse,
  partitions,
  onBrowse,
}: Readonly<{
  browse: PartitionBrowse;
  /** How many partitions the destination has, when known. One partition needs no choice. */
  partitions?: number;
  onBrowse: (next: PartitionBrowse) => void;
}>) {
  const form = useForm<Fields>({
    initialValues: fieldsOf(browse),
    validateInputOnBlur: true,
    validate: {
      partition: (v, values) => partitionProblem(values.scope, partitions, v),
      value: (v, values) => startProblem(values.from, v),
    },
  });
  const { partition, from, value } = browse;
  const { setValues, clearErrors } = form;
  useEffect(() => {
    setValues(fieldsOf({ partition, from, value }));
    clearErrors();
  }, [partition, from, value, setValues, clearErrors]);
  const needsValue = form.values.from === 'offset' || form.values.from === 'time';
  const onePartition = partitions !== 1 && form.values.scope === 'one';
  const submit = form.onSubmit((values) => {
    onBrowse({
      partition: chosenPartition(partitions, values.scope, values.partition),
      from: values.from,
      value: values.from === 'offset' || values.from === 'time' ? values.value.trim() : undefined,
    });
  }, focusFirstInvalid(form.getInputNode));
  // One number is another place in each partition.
  const offsetWords = partitions === 1 || onePartition ? 'Offset' : 'Offset, in each partition';
  let partitionField: ReactNode = null;
  if (partitions !== 1) {
    partitionField = (
      <Select
        size="xs"
        w="7.25rem"
        styles={{ root: { flex: 'none' } }}
        aria-label="Partitions"
        allowDeselect={false}
        data={SCOPE}
        value={form.values.scope}
        onChange={(v) => {
          const scope = v === 'one' ? 'one' : 'all';
          form.setFieldValue('scope', scope);
          // All partitions needs no more words, so it is read at once; one partition waits for its number.
          if (scope === 'all' && !needsValue) onBrowse({ partition: null, from: form.values.from });
        }}
      />
    );
  }
  return (
    <form noValidate onSubmit={submit} style={{ display: 'contents' }}>
      {partitionField}
      {onePartition ? (
        <NumberInput
          size="xs"
          w="7rem"
          aria-label="Partition"
          min={0}
          allowDecimal={false}
          {...form.getInputProps('partition')}
        />
      ) : null}
      <Select
        size="xs"
        w="8rem"
        styles={{ root: { flex: 'none' } }}
        aria-label="Start from"
        allowDeselect={false}
        data={BROWSE_FROM}
        {...form.getInputProps('from')}
        onChange={(v) => {
          const from = (v ?? 'earliest') as BrowseFrom;
          form.setFieldValue('from', from);
          if (from === 'earliest' || from === 'latest') {
            onBrowse({ partition: chosenPartition(partitions, form.values.scope, form.values.partition), from });
          }
        }}
      />
      {needsValue ? (
        <TextInput
          size="xs"
          w={form.values.from === 'time' ? '15rem' : '11rem'}
          styles={{ root: { flex: 'none' } }}
          aria-label={form.values.from === 'offset' ? 'Offset' : 'Time (ISO-8601)'}
          placeholder={form.values.from === 'offset' ? offsetWords : '2026-10-28T09:30:00Z'}
          description={form.values.from === 'offset' ? offsetWords : undefined}
          classNames={{ description: classes.unseen, wrapper: classes.flush }}
          {...form.getInputProps('value')}
        />
      ) : null}
      {needsValue || onePartition ? (
        <Button type="submit" size="xs" variant="default">
          Browse
        </Button>
      ) : null}
    </form>
  );
}

/**
 * What a read of a partitioned log has to say before the rows, when it is not what was asked: an offset past the end,
 * and a start that retention moved. A merged page has no single start and end, so it says so in its own words.
 */
export function PartitionNotices({
  page,
  browse,
}: Readonly<{ page: MessagePageView | undefined; browse: PartitionBrowse }>) {
  const log = page?.log;
  if (!log) return null;
  // A filtered page says how far it read in its own notice.
  const said =
    page.notice && !page.scan ? (
      <Notice tone="info" title="The start does not place this page">
        {timesInWords(page.notice)}
      </Notice>
    ) : null;
  if (browse.partition == null) {
    return (
      <>
        {said}
        {log.retentionMoved ? (
          <Notice tone="info" title="Retention removed the start of a partition">
            Records before a partition's log start are gone. That partition is read from its start.
          </Notice>
        ) : null}
      </>
    );
  }
  const asked = browse.from === 'offset' ? Number(browse.value) : null;
  return (
    <>
      {said}
      {asked !== null && asked > log.end ? (
        <Notice tone="info" title="That offset is past the end of the partition">
          {`Offset ${asked} does not exist yet in partition ${log.partition}. The log ends at offset ${log.end}.`}
        </Notice>
      ) : null}
      {log.retentionMoved ? (
        <Notice tone="info" title="Retention removed the start of the partition">
          {`Records before offset ${log.start} are gone, so the page starts there.`}
        </Notice>
      ) : null}
    </>
  );
}
