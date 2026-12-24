import { useEffect, useId, useRef, useState, type ReactNode } from 'react';
import {
  ActionIcon,
  Button,
  Collapse,
  Fieldset,
  Group,
  Modal,
  NumberInput,
  Select,
  Stack,
  Input,
  Text,
  Textarea,
  TextInput,
  VisuallyHidden,
} from '@mantine/core';
import { useForm, type UseFormReturnType } from '@mantine/form';
import { randomId } from '@mantine/hooks';
import { IconPlus, IconTrash } from '@tabler/icons-react';

import { ApiError } from '../../kernel/api/request.ts';
import { nameOf, subscriptionRefWords } from '../../kernel/api/resourceId.ts';
import { DescriptionList, type DescriptionItem } from '../../ui/DescriptionList.tsx';
import { FieldRow } from '../../ui/FieldRow.tsx';
import { focusFirstInvalid, serverFieldErrors } from '../../ui/formErrors.ts';
import { heldOf } from '../../ui/held.ts';
import { HoldToConfirm } from '../../ui/HoldToConfirm.tsx';
import { notify } from '../../ui/notify.ts';
import { Notice } from '../../ui/Notice.tsx';
import {
  useProduce,
  useProducePreview,
  useTopicBindings,
  type ProduceRequest,
  type ProduceSide,
  type ProducePreviewView,
} from './api.ts';
import { announceFailure, VERBS } from './outcomes.ts';
import dialog from '../../ui/DialogActions.module.css';
import classes from './ProduceRecord.module.css';
import { formatNumber } from '../../ui/number.ts';

type Encoding = ProduceSide['encoding'];
type HeaderEncoding = 'TEXT' | 'BASE64';

export interface SideState {
  encoding: Encoding;
  content: string;
  version: number | string;
  messageName: string;
}

interface HeaderRow {
  id: string;
  name: string;
  value: string;
  encoding: HeaderEncoding;
}

export interface ProduceForm {
  partition: number | string;
  key: SideState;
  value: SideState;
  headers: HeaderRow[];
}

/** The most headers a record may carry; the server refuses more. */
const MAX_HEADERS = 64;

/** The prefix of the driver's own record fields, which a header may not use. */
const RESERVED_HEADER = 'openbroker.';

const BASE64 = /^(?:[A-Za-z0-9+/]{4})*(?:[A-Za-z0-9+/]{2}==|[A-Za-z0-9+/]{3}=)?$/;

const emptySide = (encoding: Encoding): SideState => ({ encoding, content: '', version: '', messageName: '' });

const initial = (): ProduceForm => ({
  partition: '',
  key: emptySide('NONE'),
  value: emptySide('TEXT'),
  headers: [],
});

const HEADER_ENCODINGS: { value: HeaderEncoding; label: string }[] = [
  { value: 'TEXT', label: 'Text' },
  { value: 'BASE64', label: 'Base64' },
];

const isJson = (text: string): boolean => {
  try {
    JSON.parse(text);
    return true;
  } catch {
    return false;
  }
};

const isJsonObject = (text: string): boolean => {
  try {
    const parsed: unknown = JSON.parse(text);
    return typeof parsed === 'object' && parsed !== null && !Array.isArray(parsed);
  } catch {
    return false;
  }
};

/** What is wrong with one side's content, in words, or nothing. */
function sideProblem(side: SideState, noun: string): Record<string, string> {
  const errors: Record<string, string> = {};
  if (side.encoding === 'JSON' && !isJson(side.content)) errors.content = `Enter the ${noun} as JSON, or choose Text.`;
  if (side.encoding === 'BASE64' && !BASE64.test(side.content)) {
    errors.content = `Enter the ${noun} as base64, or choose Text.`;
  }
  if (side.encoding === 'REGISTRY') {
    if (!isJsonObject(side.content))
      errors.content = `Enter the ${noun} as a JSON object that the bound schema describes.`;
    if (side.version !== '' && !(Number.isInteger(Number(side.version)) && Number(side.version) > 0)) {
      errors.version = 'Enter a schema version as a whole number from 1, or leave it empty for the latest.';
    }
  }
  return errors;
}

/** What is wrong with the form, field by field, keyed by the field's path. An empty result means it can be previewed. */
function check({ partition, key, value, headers }: ProduceForm): Record<string, string> {
  const errors: Record<string, string> = {};
  if (partition !== '' && !(Number.isInteger(Number(partition)) && Number(partition) >= 0)) {
    errors.partition = 'Enter a partition number from 0, or leave it empty.';
  }
  for (const [path, side, noun] of [
    ['key', key, 'key'],
    ['value', value, 'value'],
  ] as const) {
    for (const [field, message] of Object.entries(sideProblem(side, noun))) errors[`${path}.${field}`] = message;
  }
  if (headers.length > MAX_HEADERS) errors.headers = `A record carries at most ${MAX_HEADERS} headers.`;
  headers.forEach((h, i) => {
    const name = h.name.trim();
    if (!name) errors[`headers.${i}.name`] = 'Name the header, or remove the row.';
    else if (name.startsWith(RESERVED_HEADER)) {
      errors[`headers.${i}.name`] =
        `A header name cannot start with "${RESERVED_HEADER}": those are the driver's own fields.`;
    }
    if (h.encoding === 'BASE64' && !BASE64.test(h.value)) {
      errors[`headers.${i}.value`] = 'Enter the value as base64, or choose Text.';
    }
  });
  return errors;
}

function sideRequest(side: SideState): ProduceSide {
  if (side.encoding === 'NONE') return { encoding: 'NONE' };
  return {
    encoding: side.encoding,
    content: side.content,
    ...(side.encoding === 'REGISTRY' && side.version !== '' ? { version: Number(side.version) } : {}),
    ...(side.encoding === 'REGISTRY' && side.messageName.trim() ? { messageName: side.messageName.trim() } : {}),
  };
}

function requestOf(values: ProduceForm): ProduceRequest {
  return {
    partition: values.partition === '' ? null : Number(values.partition),
    key: sideRequest(values.key),
    value: sideRequest(values.value),
    headers: values.headers.map((h) => ({ name: h.name.trim(), value: h.value, encoding: h.encoding })),
  };
}

/** The partition the record would land in, in words. */
function partitionWords(preview: ProducePreviewView): string {
  const { rule, partition } = preview.partition;
  const of = `of ${formatNumber(preview.partitions)}`;
  if (rule === 'EXPLICIT') return `Partition ${partition} ${of}, as chosen`;
  if (rule === 'KEY_HASH') return `Chosen by the hash of the key, among ${formatNumber(preview.partitions)} partitions`;
  return `Chosen by the producer, among ${formatNumber(preview.partitions)} partitions`;
}

/** One encoded side in words: how it is written, its size, and for a registry side the schema it was checked against. */
function sideWords(side: ProducePreviewView['key'], noun: 'key' | 'value'): string {
  const bytes = `${formatNumber(side.bytes)} bytes`;
  switch (side.encoding) {
    case 'NONE':
      return noun === 'key' ? 'No key' : 'No value: a tombstone';
    case 'TEXT':
      return `${bytes} of text`;
    case 'JSON':
      return `${bytes} of JSON`;
    case 'BASE64':
      return `${bytes}, from base64`;
    default: {
      const schema = side.subject
        ? `${side.subject}${side.version == null ? '' : ` v${side.version}`}`
        : 'the bound schema';
      const parts = [`${bytes} encoded against ${schema}`];
      if (side.messageName) parts.push(`message ${side.messageName}`);
      if (side.schemaId != null) parts.push(`schema id ${side.schemaId}`);
      parts.push(side.validated ? `validated against ${schema}` : 'not validated');
      return parts.join(', ');
    }
  }
}

function previewItems(preview: ProducePreviewView): DescriptionItem[] {
  return [
    { term: 'Topic', value: preview.topic },
    { term: 'Partition', value: partitionWords(preview) },
    { term: 'Key', value: sideWords(preview.key, 'key') },
    { term: 'Value', value: sideWords(preview.value, 'value') },
    { term: 'Headers', value: preview.headers },
    ...(preview.warnings.length > 0 ? [{ term: 'Warnings', value: preview.warnings.join(' ') }] : []),
  ];
}

type Form = UseFormReturnType<ProduceForm>;

/** One side of the record: how it is written and what it holds. Registry needs a bound schema, and says so when it has none. */
function SideEditor({
  form,
  path,
  label,
  serde,
}: Readonly<{ form: Form; path: 'key' | 'value'; label: string; serde: string | undefined }>) {
  const [more, setMore] = useState(false);
  const side = form.values[path];
  const none = side.encoding === 'NONE';
  const data = [
    { value: 'NONE', label: path === 'key' ? 'None' : 'None (a tombstone)' },
    { value: 'TEXT', label: 'Text' },
    { value: 'JSON', label: 'JSON' },
    { value: 'BASE64', label: 'Base64' },
    {
      value: 'REGISTRY',
      label: serde ? `Registry (${serde})` : 'Registry (no schema bound)',
      disabled: !serde,
    },
  ];
  return (
    <Stack gap="xs">
      <Select
        label={`${label} encoding`}
        data={data}
        allowDeselect={false}
        {...form.getInputProps(`${path}.encoding`)}
        onChange={(next) => {
          form.setFieldValue(`${path}.encoding`, (next ?? 'TEXT') as Encoding);
          form.clearFieldError(`${path}.content`);
        }}
      />
      <Textarea
        label={`${label} content`}
        className={classes.mono}
        description={
          none
            ? path === 'key'
              ? 'No key is written.'
              : 'No value is written: the record deletes its key on compaction.'
            : side.encoding === 'REGISTRY'
              ? 'A JSON object, encoded against the schema bound to this side. A schema is never registered here.'
              : undefined
        }
        disabled={none}
        autosize
        minRows={path === 'value' ? 4 : 2}
        {...form.getInputProps(`${path}.content`)}
      />
      {side.encoding === 'REGISTRY' ? (
        <div>
          <Button size="compact-xs" variant="subtle" aria-expanded={more} onClick={() => setMore((open) => !open)}>
            Schema version and message name
          </Button>
          <Collapse expanded={more}>
            <FieldRow>
              <NumberInput
                label={`${label} schema version`}
                description="The latest when empty."
                min={1}
                allowDecimal={false}
                {...form.getInputProps(`${path}.version`)}
              />
              <TextInput
                label={`${label} message name`}
                description="For a Protobuf schema with several messages."
                {...form.getInputProps(`${path}.messageName`)}
              />
            </FieldRow>
          </Collapse>
        </div>
      ) : null}
    </Stack>
  );
}

function HeadersEditor({ form }: Readonly<{ form: Form }>) {
  return (
    <Fieldset legend="Headers">
      <Stack gap="xs">
        {form.values.headers.length === 0 ? (
          <Text size="sm" c="dimmed">
            No headers. A header is a named value that travels with the record.
          </Text>
        ) : null}
        {form.errors.headers ? <Input.Error role="alert">{form.errors.headers}</Input.Error> : null}
        {form.values.headers.map((h, i) => (
          <FieldRow key={h.id}>
            <TextInput label="Name" size="xs" {...form.getInputProps(`headers.${i}.name`)} />
            <TextInput label="Value" size="xs" {...form.getInputProps(`headers.${i}.value`)} />
            <Select
              label="Encoding"
              size="xs"
              w="7rem"
              data={HEADER_ENCODINGS}
              allowDeselect={false}
              {...form.getInputProps(`headers.${i}.encoding`)}
            />
            <ActionIcon
              variant="subtle"
              aria-label={`Remove header ${i + 1}`}
              onClick={() => form.removeListItem('headers', i)}
            >
              <IconTrash size="1rem" aria-hidden />
            </ActionIcon>
          </FieldRow>
        ))}
        <div>
          <Button
            size="xs"
            variant="default"
            leftSection={<IconPlus size="1rem" aria-hidden />}
            onClick={() => form.insertListItem('headers', { id: randomId(), name: '', value: '', encoding: 'TEXT' })}
          >
            Add header
          </Button>
        </div>
      </Stack>
    </Fieldset>
  );
}

/** The server's field path (`headers[0].name`) as the form names it (`headers.0.name`). */
const formPath = (field: string): string => field.replaceAll(/\[(\d+)\]/g, '.$1');

const FIELDS = ['partition', 'key.content', 'value.content', 'key.version', 'value.version'];

/** The fields the server may name, including each header row's, as the form knows them. */
function knownFields(values: ProduceForm): string[] {
  return [...FIELDS, ...values.headers.flatMap((_, i) => [`headers.${i}.name`, `headers.${i}.value`])];
}

/**
 * Produce one record to a topic: write the key, value and headers, preview what would be written and where, then
 * confirm by holding. What was previewed is what is written; editing anything clears the preview, and a topic or
 * schema that changed since refuses the write and asks for a new preview (ADR-0240).
 */
export function ProduceRecord({
  clusterId,
  subscriptionName,
  topicId,
  opened,
  onClose,
  title,
  lead,
  draft,
  waiting,
}: Readonly<{
  clusterId: string;
  subscriptionName: string;
  /** The topic's resource id, the destination the subscription reads. Unknown until that has loaded. */
  topicId: string | undefined;
  opened: boolean;
  onClose: () => void;
  title?: string;
  /** Shown above the fields, such as which topic to produce to. */
  lead?: ReactNode;
  /** What to fill the form with, once it is known. */
  draft?: ProduceForm;
  /** Shown in place of the form until there is a draft. */
  waiting?: ReactNode;
}>) {
  // The topic is the resource's, never read out of the subscription's name. Until it loads the header's words stand in.
  const words = subscriptionRefWords(subscriptionName);
  const topic = topicId ? nameOf(topicId) : undefined;
  const hintId = useId();
  const bindings = useTopicBindings(clusterId);
  const serdeOf = (side: 'key' | 'value') =>
    topic === undefined ? undefined : bindings.data?.data.find((b) => b.topic === topic && b.side === side)?.serde;
  const [previewed, setPreview] = useState<{ of: string | undefined; view: ProducePreviewView } | null>(null);
  // A preview is of one topic: with another chosen it is no longer what would be written.
  const preview = previewed && previewed.of === topicId ? previewed.view : null;
  const [stale, setStale] = useState(false);
  const [problem, setProblem] = useState<string | null>(null);
  const [announcement, setAnnouncement] = useState('');
  const previewRef = useRef<HTMLDivElement>(null);
  const previewing = useProducePreview(clusterId, topicId);
  const produce = useProduce(clusterId, topicId, subscriptionName);

  const form = useForm<ProduceForm>({
    initialValues: initial(),
    validateInputOnBlur: true,
    validate: check,
    // Anything edited after a preview is a different record: preview it again.
    onValuesChange: () => {
      setPreview(null);
      setStale(false);
    },
  });

  const filled = useRef<typeof draft>(undefined);
  useEffect(() => {
    if (!draft || filled.current === draft) return;
    filled.current = draft;
    form.setValues(draft);
  }, [draft, form]);

  const announce = (text: string) => setAnnouncement(text);

  const showPreview = (values: ProduceForm) => {
    setProblem(null);
    previewing.mutate(requestOf(values), {
      onSuccess: (result) => {
        setStale(false);
        setPreview({ of: topicId, view: result });
      },
      onError: (e) => {
        const named = serverFieldErrors(
          { fieldErrors: e.fieldErrors.map((f) => ({ ...f, field: formPath(f.field) })) },
          knownFields(values),
        );
        if (Object.keys(named).length > 0) {
          form.setErrors(named);
          announce(Object.values(named)[0]!);
          return;
        }
        setProblem(e.message);
        announce(e.message);
      },
    });
  };

  const requestPreview = form.onSubmit(showPreview, focusFirstInvalid(form.getInputNode));

  const confirm = () => {
    if (!preview) return;
    const values = form.values;
    const shown = preview.topic;
    produce.mutate(
      { ...requestOf(values), etag: preview.etag },
      {
        onSuccess: (result) => {
          // A form filled from a record goes with its dialog: in doubt, that one stays open.
          if (!draft || !('inDoubt' in result)) onClose();
          if ('inDoubt' in result) {
            // Keep what was typed: producing again after a look at the topic is one step.
            notify.inDoubt({ action: VERBS.produce, subject: `a record to topic "${shown}"`, detail: result.detail });
            announce(
              `The send is in doubt: the broker did not confirm it. Check the topic's latest offsets before producing again.`,
            );
            return;
          }
          const where = result.reported
            ? `to partition ${result.partition} at offset ${formatNumber(result.offset ?? 0)}`
            : `to ${shown}: accepted, offset not reported`;
          notify.succeeded({ action: VERBS.produce, subject: where });
          announce(`Produced ${where}`);
          form.setValues(initial());
          form.resetDirty();
          setPreview(null);
        },
        onError: (e) => {
          if (e instanceof ApiError && e.status === 412) {
            setPreview(null);
            setStale(true);
            announce('The topic or its schema changed since the preview. Preview again.');
            return;
          }
          if (e instanceof ApiError && e.status === 400) {
            const named = serverFieldErrors(
              { fieldErrors: e.fieldErrors.map((f) => ({ ...f, field: formPath(f.field) })) },
              knownFields(values),
            );
            if (Object.keys(named).length > 0) {
              setPreview(null);
              form.setErrors(named);
              announce(Object.values(named)[0]!);
              return;
            }
          }
          const held = heldOf(e);
          announceFailure('produce', `a record to topic "${shown}"`, e, onClose);
          announce(held ? 'The record was sent for approval and has not been produced.' : e.message);
        },
      },
    );
  };

  // A preview that arrives below the fold is brought into view; the fields above it do not move.
  useEffect(() => {
    if (!preview) return;
    const reduced = globalThis.matchMedia?.('(prefers-reduced-motion: reduce)').matches;
    previewRef.current?.scrollIntoView?.({ block: 'nearest', behavior: reduced ? 'auto' : 'smooth' });
  }, [preview]);

  const busy = previewing.isPending || produce.isPending;

  return (
    <>
      <VisuallyHidden role="status" aria-live="polite">
        {announcement}
      </VisuallyHidden>
      <Modal
        opened={opened}
        onClose={onClose}
        title={title ?? `Produce to ${topic ?? words}`}
        size="lg"
        closeOnEscape={!busy}
        closeOnClickOutside={!busy}
      >
        {waiting ?? (
          <form onSubmit={requestPreview} noValidate>
            <Stack gap="sm">
              {lead}
              <NumberInput
                label="Partition"
                description="Chosen by the key's hash or the producer when empty."
                min={0}
                allowDecimal={false}
                className={classes.partition}
                {...form.getInputProps('partition')}
              />
              <SideEditor form={form} path="key" label="Key" serde={serdeOf('key')} />
              <SideEditor form={form} path="value" label="Value" serde={serdeOf('value')} />
              <HeadersEditor form={form} />
              {problem ? (
                <Notice tone="danger" title="The record cannot be produced">
                  {problem}
                </Notice>
              ) : null}
              {stale ? (
                <Notice
                  tone="warning"
                  title="The preview is out of date"
                  action={
                    <Button size="xs" variant="default" onClick={() => showPreview(form.values)}>
                      Preview again
                    </Button>
                  }
                >
                  The topic or its schema changed since the preview. Preview again.
                </Notice>
              ) : null}
              {preview ? (
                <div ref={previewRef} className={classes.preview} role="group" aria-label="Preview">
                  <DescriptionList items={previewItems(preview)} label="Record preview" />
                </div>
              ) : null}
              {/* The next action stays in view however long the form and the preview grow. */}
              {/* One row, in the order the steps go: Cancel, Preview, then the hold that writes. What the hold waits
                for is said under it, as the hold's own hint. */}
              <div className={dialog.foot}>
                <Group justify="space-between" align="flex-start" gap="sm" wrap="nowrap">
                  {/* What the next step waits for, on the form's own edge rather than in small print under the hold. */}
                  <Text size="sm" c="dimmed" id={hintId} className={classes.step}>
                    {topicId
                      ? preview
                        ? 'This is what will be written. Hold to produce it.'
                        : 'Preview the record first. What is previewed is what is written.'
                      : draft
                        ? 'Choose the topic to produce to.'
                        : 'Reading the topic. Preview is available once it is known.'}
                  </Text>
                  <Group gap="sm" wrap="nowrap" align="flex-start">
                    <Button variant="default" onClick={onClose} disabled={busy}>
                      Cancel
                    </Button>
                    <Button
                      type="submit"
                      // Preview is the primary step until there is a preview; then the hold that writes it is.
                      variant={preview ? 'default' : 'filled'}
                      loading={previewing.isPending}
                      disabled={!topicId}
                      aria-describedby={topicId ? undefined : hintId}
                    >
                      Preview
                    </Button>
                    <HoldToConfirm
                      tone="default"
                      label={`Produce 1 record to ${preview?.topic ?? topic ?? words}`}
                      loading={produce.isPending}
                      disabled={!preview}
                      disabledHint=""
                      describedBy={preview ? undefined : hintId}
                      onConfirm={confirm}
                    />
                  </Group>
                </Group>
              </div>
            </Stack>
          </form>
        )}
      </Modal>
    </>
  );
}
