import { useMemo, useState, type ReactNode } from 'react';
import { Button, Collapse, CopyButton, Drawer, Group, SegmentedControl, Stack, Text } from '@mantine/core';
import { CodeHighlight } from '@mantine/code-highlight';

import { useMessageDetail, type ListedOn, type MessageDetailView } from './api.ts';
import { BodyCode } from './BodyCode.tsx';
import { HexDump } from './HexDump.tsx';
import { JsonTree } from './JsonTree.tsx';
import { detectPayload, messageTypeName, unavailableMessage } from './payload.ts';
import { absoluteLabel } from '../../kernel/time/time.ts';
import { useDisplayZone } from '../../kernel/time/timezone.ts';
import { DescriptionList, type DescriptionItem } from '../../ui/DescriptionList.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { Notice } from '../../ui/Notice.tsx';
import { LoadingState } from '../../ui/LoadingState.tsx';
import { GovernedValue, RedactionMarks, WithheldNotice } from '../../ui/RedactedValue.tsx';
import { redactionsAt } from '../../ui/redactions.ts';
import { download } from '../../ui/download.ts';
import { FocusableScroll } from '../../ui/FocusableScroll.tsx';
import { Section } from '../../ui/Section.tsx';
import { StatusBadge } from '../../ui/StatusBadge.tsx';

import classes from './MessageDetailPanel.module.css';
import { formatNumber } from '../../ui/number.ts';

type Redactions = MessageDetailView['redactions'];

const FILE_EXTENSION: Record<string, string> = { json: 'json', xml: 'xml' };

/**
 * Raises the per-message body/property cap. Mirrors
 * {@code BrokerXmlSnippets.forMessageBodyLimit()} on the backend — shown next to
 * a truncated body so the operator has the exact change to make (non-negotiable
 * #5). This is a per-message disclosure, not a capability gate.
 */
const RAISE_LIMIT_SNIPPET = `<address-settings>
  <address-setting match="#">
    <management-message-attribute-size-limit>-1</management-message-attribute-size-limit>
  </address-setting>
</address-settings>`;

/** One typed group of the message's properties, as terms and values. */
function PropertySection({
  title,
  entries,
  redactions,
}: Readonly<{
  title: string;
  entries: [string, unknown][];
  redactions: Redactions;
}>) {
  if (entries.length === 0) return null;
  const items: DescriptionItem[] = entries.map(([k, v]) => ({
    term: k,
    value: <GovernedValue value={v} redactions={redactionsAt(redactions, 'PROPERTY', k)} />,
  }));
  return (
    <Section headingLevel={3} title={title}>
      <DescriptionList items={items} label={title} />
    </Section>
  );
}

/**
 * The body, with its format named and — when the format actually parsed — indented
 * and highlighted. Everything here is client-side: the body is already in the
 * browser, so nothing is sent back to be classified.
 */
function MessageBody({
  body,
  bodyEncoding,
  bodyCompression,
  contentType,
  bodyTruncated,
  stringProperties,
  messageId,
  redactions,
  withheld,
}: Readonly<{
  body: string | null;
  bodyEncoding: string;
  bodyCompression?: string | null;
  contentType?: string | null;
  bodyTruncated: boolean;
  stringProperties: Record<string, string>;
  messageId: string;
  redactions: Redactions;
  withheld: MessageDetailView['withheld'];
}>) {
  const bodyRedactions = redactionsAt(redactions, 'BODY');
  const masked = bodyRedactions.some((r) => !r.clear);
  const [view, setView] = useState<BodyView>('formatted');
  const detected = useMemo(
    () => detectPayload({ body, bodyEncoding, bodyCompression, contentType, bodyTruncated, stringProperties }),
    [body, bodyEncoding, bodyCompression, contentType, bodyTruncated, stringProperties],
  );
  const tree = useMemo(() => parsedJson(detected), [detected]);

  const raw = body ?? '';
  const shown = view !== 'raw' && detected.formatted !== null ? detected.formatted : raw;
  const note = unavailableMessage(detected);

  const downloadBody = () => downloadMessageBody(messageId, bodyEncoding, raw, detected.format);

  return (
    <Section
      headingLevel={3}
      title="Body"
      description={
        <Group gap="sm">
          <StatusBadge>{detected.label}</StatusBadge>
          {detected.source === 'declared' ? <span>declared by the producer</span> : null}
        </Group>
      }
      actions={
        <>
          {detected.formatted !== null ? (
            <SegmentedControl
              size="xs"
              aria-label="Body view"
              value={view}
              onChange={(v) => setView(v as BodyView)}
              data={viewOptions(tree !== null)}
            />
          ) : null}
          <CopyButton value={raw}>
            {({ copied, copy }) => (
              <Button size="compact-xs" variant="default" onClick={copy}>
                {copied ? 'Copied' : 'Copy'}
              </Button>
            )}
          </CopyButton>
          <Button size="compact-xs" variant="default" onClick={downloadBody}>
            Download
          </Button>
        </>
      }
    >
      <RedactionMarks redactions={bodyRedactions} />
      {masked ? (
        <Text size="xs" c="dimmed">
          Copy and Download carry the body as shown here, with sensitive values masked.
        </Text>
      ) : null}
      <WithheldNotice withheld={withheld} />

      {body === null && withheld.length > 0 ? null : (
        <BodyContent
          tree={view === 'tree' ? tree : null}
          bytes={detected.bytes}
          code={shown || '(empty)'}
          language={(view === 'formatted' && detected.highlightLanguage) || 'text'}
        />
      )}

      {note ? (
        <Text size="xs" c="dimmed">
          {note}
          {detected.unavailable === 'truncated' ? ' See the truncation notice below.' : ''}
        </Text>
      ) : null}
    </Section>
  );
}

type BodyView = 'formatted' | 'tree' | 'raw';

/** Formatted and Raw always; Tree only for a body that parsed as JSON. */
function viewOptions(withTree: boolean): { label: string; value: BodyView }[] {
  return [
    { label: 'Formatted', value: 'formatted' },
    ...(withTree ? [{ label: 'Tree', value: 'tree' as const }] : []),
    { label: 'Raw', value: 'raw' },
  ];
}

/** The body as a value for the tree. Offered only for JSON that parsed, so it inherits every formatting ceiling. */
function parsedJson(detected: ReturnType<typeof detectPayload>): unknown {
  return detected.format === 'json' && detected.formatted !== null ? JSON.parse(detected.formatted) : null;
}

/** A binary body is handed over as its bytes, not as the base64 that carried it. */
function downloadMessageBody(messageId: string, bodyEncoding: string, raw: string, format: string): void {
  if (bodyEncoding === 'BASE64') {
    download(`message-${messageId}.bin`, new Blob([base64Bytes(raw)]));
  } else {
    download(`message-${messageId}.${FILE_EXTENSION[format] ?? 'txt'}`, raw);
  }
}

function base64Bytes(base64: string): Uint8Array<ArrayBuffer> {
  const binary = atob(base64.replaceAll(/\s/g, ''));
  const out = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i++) out[i] = binary.codePointAt(i)!;
  return out;
}

/** The body as bytes when it is binary, as a tree when asked for, otherwise as highlighted text. */
function BodyContent({
  tree,
  bytes,
  code,
  language,
}: Readonly<{ tree: unknown; bytes: Uint8Array | null; code: string; language: string }>) {
  if (bytes) return <HexDump bytes={bytes} />;
  if (tree !== null) return <JsonTree value={tree} />;
  return <BodyCode code={code} language={language} />;
}

/**
 * What a log record is: where it sits, when it was written and its key. A record has no type, priority, durability or
 * expiry, so none is claimed.
 */
function RecordFacts({ m, partition }: Readonly<{ m: MessageDetailView; partition?: number }>) {
  const items: DescriptionItem[] = [
    ...(partition === undefined ? [] : [{ term: 'Partition', value: partition }]),
    { term: 'Offset', value: m.position },
    { term: 'Written', value: m.timestamp ? absoluteLabel(m.timestamp) : 'No timestamp' },
    { term: 'Size', value: `${formatNumber(m.size)} bytes` },
    ...(m.key
      ? [
          {
            term: 'Key',
            value: <GovernedValue value={m.key} redactions={redactionsAt(m.redactions, 'HEADER', 'key')} />,
          },
        ]
      : [{ term: 'Key', value: 'No key' }]),
    ...(m.tombstone ? [{ term: 'Value', value: 'None: a tombstone' }] : []),
  ];
  return (
    <Section headingLevel={3} title="Record">
      <DescriptionList items={items} columns={2} label="Record" />
    </Section>
  );
}

/** What the message is and when it was enqueued, plus the identifying headers it carries. */
function Headers({ m }: Readonly<{ m: MessageDetailView }>) {
  const header = (term: string, value: string | null | undefined, name: string): DescriptionItem[] =>
    value
      ? [{ term, value: <GovernedValue value={value} redactions={redactionsAt(m.redactions, 'HEADER', name)} /> }]
      : [];
  const items: DescriptionItem[] = [
    // A queue's message has each of these; a log record has none, and is read by {@link RecordFacts}.
    ...(m.type == null ? [] : [{ term: 'Type', value: messageTypeName(m.type) }]),
    ...(m.durable == null ? [] : [{ term: 'Durability', value: m.durable ? 'durable' : 'non-durable' }]),
    ...(m.priority == null ? [] : [{ term: 'Priority', value: m.priority }]),
    { term: 'Size', value: `${formatNumber(m.size)} bytes` },
    { term: 'Enqueued', value: absoluteLabel(m.timestamp) },
    ...(m.expiration == null
      ? []
      : [{ term: 'Expiration', value: m.expiration > 0 ? absoluteLabel(m.expiration) : 'never' }]),
    ...header('Group', m.groupId, 'groupId'),
    ...header('Correlation ID', m.correlationId, 'correlationId'),
    ...header('User ID', m.userId, 'userId'),
    // A log record's key is governed as a header: a masked one arrives as its marker, with the mark beside it.
    ...header('Key', m.key, 'key'),
  ];
  return (
    <Section headingLevel={3} title="Headers">
      <DescriptionList items={items} columns={2} label="Message headers" />
    </Section>
  );
}

/** The headers a log record carries, each with how its bytes are written and whether a content rule masks it. */
function RecordHeaders({ m }: Readonly<{ m: MessageDetailView }>) {
  const headers = m.headers ?? [];
  if (headers.length === 0) return null;
  const items: DescriptionItem[] = headers.map((h) => ({
    term: h.name,
    value: (
      <Group gap="sm" wrap="nowrap">
        <span>{h.value}</span>
        <StatusBadge>{h.encoding === 'TEXT' ? 'Text' : 'Base64'}</StatusBadge>
        {h.masked ? <StatusBadge tone="info">Masked</StatusBadge> : null}
      </Group>
    ),
  }));
  return (
    <Section headingLevel={3} title="Record headers">
      <DescriptionList items={items} label="Record headers" />
    </Section>
  );
}

/** What the broker clipped, and the exact change that lifts the limit. */
function TruncationNotice({ m }: Readonly<{ m: MessageDetailView }>) {
  if (!m.bodyTruncated) return null;
  return (
    <Notice tone="warning" title="This message is truncated">
      <Stack gap="xs">
        <Text size="sm">
          The broker clipped the body and property values at{' '}
          {m.observedLimitBytes == null ? 'its limit' : `${m.observedLimitBytes} bytes`} (
          <code>management-message-attribute-size-limit</code>). To see the whole message, connect the Core client, or
          raise the limit in <code>broker.xml</code> and browse again:
        </Text>
        <CodeHighlight code={RAISE_LIMIT_SNIPPET} language="xml" />
      </Stack>
    </Notice>
  );
}

const DECODE_REASONS: Record<string, string> = {
  'no-schema-id': "This payload does not start with a schema id, so the topic's schema cannot read it.",
  'schema-not-found': 'The registry does not hold the schema id this payload names.',
  'serde-not-registered': 'This installation does not run the serde named for this payload.',
  'serde-refused': 'The serde refused this payload.',
  'no-registry': 'This payload was not decoded (no-registry).',
  truncated: 'The body was cut short of its schema, so it was not decoded.',
};

/** Why a payload was not decoded, in words; a tombstone has no payload to decode, and says so. */
function decodeReason(reason: string | undefined, tombstone: boolean): string {
  if (tombstone && reason === 'no-schema-id') return 'A tombstone has no value, so there is nothing to decode.';
  return DECODE_REASONS[reason ?? ''] ?? reason ?? 'The payload was not decoded.';
}

/** The bytes, behind a disclosure, once a record is the thing to read. */
function RawBytes({ children }: Readonly<{ children: ReactNode }>) {
  const [open, setOpen] = useState(false);
  return (
    <Stack gap="xs">
      <Button variant="subtle" size="compact-sm" aria-expanded={open} onClick={() => setOpen((value) => !value)}>
        {open ? 'Hide raw bytes' : 'Show raw bytes'}
      </Button>
      <Collapse expanded={open}>{children}</Collapse>
    </Stack>
  );
}

function messageBody(m: MessageDetailView) {
  return (
    <MessageBody
      body={m.body ?? null}
      bodyEncoding={m.bodyEncoding}
      bodyCompression={m.bodyCompression}
      contentType={m.contentType}
      bodyTruncated={m.bodyTruncated}
      stringProperties={m.stringProperties}
      messageId={m.position}
      redactions={m.redactions}
      withheld={m.withheld}
    />
  );
}

/**
 * A decoded record is the primary view, with the bytes behind a disclosure. An undecoded payload shows
 * the bytes and the reason, never an empty record standing in for it.
 */
function KeyRecord({ decodedKey }: Readonly<{ decodedKey: MessageDetailView['decodedKey'] }>) {
  if (!decodedKey) return null;
  if (decodedKey.record != null) {
    return (
      <Section headingLevel={3} title="Key record" description={decodedKey.subject ?? undefined}>
        <JsonTree value={decodedKey.record} />
      </Section>
    );
  }
  // A plain key has no schema id. That is not a failure, and neither is a cluster with no registry.
  if (decodedKey.reason && decodedKey.reason !== 'no-schema-id' && decodedKey.reason !== 'no-registry') {
    return (
      <Notice tone="warning" title="This key was not decoded">
        {DECODE_REASONS[decodedKey.reason] ?? decodedKey.reason}
      </Notice>
    );
  }
  return null;
}

function Payload({ m }: Readonly<{ m: MessageDetailView }>) {
  const body = messageBody(m);
  const decoded = m.decoded;
  const keyRecord = <KeyRecord decodedKey={m.decodedKey} />;
  if (!decoded) {
    return (
      <Stack gap="sm">
        {keyRecord}
        {body}
      </Stack>
    );
  }
  if (decoded.reason || decoded.record == null) {
    return (
      <Stack gap="sm">
        {keyRecord}
        <Notice tone="warning" title="This payload was not decoded">
          {decodeReason(decoded.reason, m.tombstone)}
        </Notice>
        {body}
      </Stack>
    );
  }
  const meta = [decoded.type, decoded.subject, decoded.schemaId != null ? `id ${decoded.schemaId}` : null]
    .filter(Boolean)
    .join(' · ');
  return (
    <Stack gap="sm">
      {keyRecord}
      <Section headingLevel={3} title="Record" description={meta || undefined}>
        <JsonTree value={decoded.record} />
      </Section>
      <RawBytes>{body}</RawBytes>
    </Stack>
  );
}

/** The message itself: its headers, every property table, the body, and the truncation notice. */
function MessageDetailContent({ m, partition }: Readonly<{ m: MessageDetailView; partition?: number }>) {
  // A log has no node, and none of a queue's envelope.
  const log = m.node == null;
  return (
    <Stack gap="lg" className={classes.bounded}>
      {log ? <RecordFacts m={m} partition={partition} /> : <Headers m={m} />}
      <RecordHeaders m={m} />

      <PropertySection
        title="String properties"
        entries={Object.entries(m.stringProperties)}
        redactions={m.redactions}
      />
      <PropertySection title="Integer properties" entries={Object.entries(m.intProperties)} redactions={m.redactions} />
      <PropertySection title="Long properties" entries={Object.entries(m.longProperties)} redactions={m.redactions} />
      <PropertySection
        title="Double properties"
        entries={Object.entries(m.doubleProperties)}
        redactions={m.redactions}
      />
      <PropertySection
        title="Boolean properties"
        entries={Object.entries(m.booleanProperties)}
        redactions={m.redactions}
      />

      <Payload m={m} />

      <TruncationNotice m={m} />
    </Stack>
  );
}

/** A record of a log is named by where it sits; a queue's message by its id. */
function drawerTitle(messageId: string | null, partition: number | undefined): string {
  if (!messageId) return '';
  return partition === undefined ? `Message ${messageId}` : `Partition ${partition} · offset ${messageId}`;
}

export function MessageDetailPanel({
  clusterId,
  subscriptionName,
  messageId,
  node,
  filter,
  partition,
  resourceId,
  listedOn,
  onClose,
}: Readonly<{
  clusterId: string;
  subscriptionName: string;
  messageId: string | null;
  node?: string;
  filter?: string;
  partition?: number;
  /** Canonical id of the row's resource. A name alone is read as the cluster's subscription kind. */
  resourceId?: string;
  /** The page of a queue it was listed on. */
  listedOn?: ListedOn;
  onClose: () => void;
}>) {
  const detail = useMessageDetail(
    clusterId,
    subscriptionName,
    messageId,
    node,
    filter,
    partition,
    resourceId,
    listedOn,
  );
  const m = detail.data;
  // Absolute timestamps here read the display zone from module state, so this
  // subscribes the view to a zone change (`app/timezone.ts`).
  useDisplayZone();

  return (
    <Drawer
      opened={messageId !== null}
      onClose={onClose}
      position="right"
      size="xl"
      scrollAreaComponent={FocusableScroll}
      title={drawerTitle(messageId, partition)}
    >
      {detail.isPending ? <LoadingState label="Loading the message" blockSize="20rem" /> : null}
      {detail.isError ? <ErrorState error={detail.error} onRetry={() => void detail.refetch()} /> : null}
      {m ? <MessageDetailContent m={m} partition={partition} /> : null}
    </Drawer>
  );
}
