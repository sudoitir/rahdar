import { useEffect, useMemo, useRef, type ReactNode } from 'react';
import { ActionIcon, Button, CopyButton, Group, Menu, Tabs, Text } from '@mantine/core';
import { IconDots, IconX } from '@tabler/icons-react';

import { DescriptionList, type DescriptionItem } from '../../ui/DescriptionList.tsx';
import { subscriptionLabel } from '../../kernel/api/resourceId.ts';
import { ICON } from '../../ui/icons.ts';
import { RedactionMarks } from '../../ui/RedactedValue.tsx';
import { redactionsAt } from '../../ui/redactions.ts';
import { Section } from '../../ui/Section.tsx';
import { StatusBadge } from '../../ui/StatusBadge.tsx';
import { useKeysWithin } from './useKeysWithin.ts';
import { BodyCode, HexDump } from '../messages/index.ts';
import { useVerifyMessage, type SearchRow } from './api.ts';
import { quoteLiteral } from './queryEdits.ts';
import { SYSTEM_WORD } from './scopeLabels.ts';
import classes from './Inspector.module.css';

/** What a value's menu asks the page to do to the query. The text edits are the page's (design 2.9). */
export type ValueAction =
  { kind: 'only' | 'exclude'; field: string; literal: string } | { kind: 'groupBy'; field: string };

/** Why the three query actions are off for a masked value. */
export const MASKED_REASON = 'The value is masked for you';

/** A value as a SQL literal: a number or a boolean as itself, everything else as a quoted string. */
export function literalOf(value: unknown): string {
  if (typeof value === 'number' || typeof value === 'boolean') return String(value);
  return quoteLiteral(typeof value === 'object' ? JSON.stringify(value) : String(value));
}

/** A name that can follow `props.` or `headers.` in a query as written. */
const WRITABLE = /^[\w.-]+$/;

interface Entry {
  name: string;
  /** The field as the query writes it. */
  field: string;
  value: unknown;
  masked: boolean;
  /** Only a property can become a column. */
  column: boolean;
}

function entriesOf(row: SearchRow): { headers: Entry[]; properties: Entry[] } {
  const fixed: [string, unknown][] = [
    ['messageId', row.messageId],
    ['priority', row.priority],
    ['durable', row.durable],
    ['expiration', row.expiration],
    ['size', row.size],
    ['messageType', row.messageType],
    ['jmsType', row.jmsType],
    ['correlationId', row.correlationId],
    ['groupId', row.groupId],
    ['userId', row.userId],
    ['replyTo', row.replyTo],
  ];
  const kafka = row.ext?.kafka;
  const rabbit = row.ext?.rabbitmq;
  const own: [string, unknown][] = [
    ...(kafka
      ? ([
          ['partition', kafka.partition],
          ['offset', kafka.offset],
          ['key', kafka.key],
        ] as [string, unknown][])
      : []),
    ...(rabbit
      ? ([
          ['exchange', rabbit.exchange],
          ['routingKey', rabbit.routingKey],
        ] as [string, unknown][])
      : []),
  ];
  const redactions = row.redactions ?? [];
  const masked = (location: 'HEADER' | 'PROPERTY', name: string) =>
    redactionsAt(redactions, location, name).some((r) => !r.clear);
  const headers = [...fixed, ...own]
    .filter(([, v]) => v !== undefined && v !== null && v !== '')
    .map<Entry>(([name, value]) => ({ name, field: name, value, masked: masked('HEADER', name), column: false }));
  const properties = Object.entries(row.properties ?? {}).map<Entry>(([name, value]) => ({
    name,
    field: `props.${name}`,
    value,
    masked: masked('PROPERTY', name),
    column: true,
  }));
  return { headers, properties };
}

/** The body as text to read: JSON indented, anything else as it came. */
export function bodyView(row: SearchRow): { code: string; language: string; note: string | null } {
  if (row.decoded?.reason) {
    return { code: row.body ?? '', language: 'text', note: `Not decoded: ${row.decoded.reason}` };
  }
  const body = row.body ?? '';
  try {
    return { code: JSON.stringify(JSON.parse(body), null, 2), language: 'json', note: null };
  } catch {
    return { code: body, language: 'text', note: null };
  }
}

function ValueRow({
  entry,
  row,
  onAction,
  onAddColumn,
}: Readonly<{
  entry: Entry;
  row: SearchRow;
  onAction: (action: ValueAction) => void;
  onAddColumn?: (name: string) => void;
}>) {
  const writable = WRITABLE.test(entry.name);
  const off = entry.masked ? MASKED_REASON : writable ? undefined : 'This name cannot be written in a query';
  const location = entry.column ? 'PROPERTY' : 'HEADER';
  const text = String(typeof entry.value === 'object' ? JSON.stringify(entry.value) : entry.value);
  return (
    <div className={classes.value}>
      <div className={classes.text}>
        {entry.masked ? (
          <Text size="xs" ff="monospace">
            Masked
          </Text>
        ) : (
          <Text size="xs" ff="monospace" className={classes.wrap}>
            {text}
          </Text>
        )}
        <RedactionMarks redactions={redactionsAt(row.redactions ?? [], location, entry.name)} />
      </div>
      <Menu position="bottom-end" withinPortal>
        <Menu.Target>
          <ActionIcon variant="subtle" size="sm" aria-label={`Actions for ${entry.name}`}>
            <IconDots size={ICON.md} aria-hidden />
          </ActionIcon>
        </Menu.Target>
        <Menu.Dropdown>
          {off ? <Menu.Label>{off}</Menu.Label> : null}
          <Menu.Item
            disabled={off !== undefined}
            onClick={() => onAction({ kind: 'only', field: entry.field, literal: literalOf(entry.value) })}
          >
            Only this
          </Menu.Item>
          <Menu.Item
            disabled={off !== undefined}
            onClick={() => onAction({ kind: 'exclude', field: entry.field, literal: literalOf(entry.value) })}
          >
            Exclude
          </Menu.Item>
          <Menu.Item disabled={off !== undefined} onClick={() => onAction({ kind: 'groupBy', field: entry.field })}>
            Group by
          </Menu.Item>
          {entry.column && onAddColumn ? (
            <Menu.Item onClick={() => onAddColumn(entry.name)}>Add as column</Menu.Item>
          ) : null}
          {entry.masked ? null : (
            <Menu.Item onClick={() => void navigator.clipboard?.writeText(text)}>Copy value</Menu.Item>
          )}
        </Menu.Dropdown>
      </Menu>
    </div>
  );
}

function VerifyBlock({ row }: Readonly<{ row: SearchRow }>) {
  const verify = useVerifyMessage();
  if (row.source !== 'INDEX') return null;
  const captured = row.origin === 'CAPTURED';
  const unverifiable = captured && row.sourceMessageId == null;
  const verdict = verify.data?.presence;
  if (verdict === 'PRESENT') return <StatusBadge>Still on the broker</StatusBadge>;
  if (verdict === 'GONE') return <StatusBadge tone="warning">No longer on the broker</StatusBadge>;
  if (verdict) return <StatusBadge>Could not tell</StatusBadge>;
  return (
    <>
      <Button
        size="compact-xs"
        variant="default"
        loading={verify.isPending}
        disabled={unverifiable}
        onClick={() =>
          verify.mutate({
            clusterId: row.clusterId,
            nodeId: row.nodeId ?? '',
            subscription: row.subscription ?? '',
            messageId: (captured ? row.sourceMessageId : row.messageId) ?? '0',
            timestamp: row.timestamp ?? 0,
          })
        }
      >
        Verify on broker
      </Button>
      {unverifiable ? (
        <Text size="xs" c="dimmed">
          The broker did not record which message this copy came from.
        </Text>
      ) : null}
      {verify.isError ? (
        <Text size="xs" c="var(--as-danger)">
          Could not ask: {verify.error.message}
        </Text>
      ) : null}
    </>
  );
}

function ListTab({
  entries,
  empty,
  children,
}: Readonly<{ entries: Entry[]; empty: string; children: (e: Entry) => ReactNode }>) {
  if (entries.length === 0) {
    return (
      <Text size="sm" c="dimmed">
        {empty}
      </Text>
    );
  }
  const items: DescriptionItem[] = entries.map((e) => ({ term: e.name, value: children(e) }));
  return <DescriptionList items={items} stacked oneLine={false} />;
}

/**
 * One message, beside the grid (design 2.6): where it came from, its body, properties, headers and raw bytes. Each header
 * and property carries a menu that edits the query (Only this, Exclude, Group by), adds the property as a column or
 * copies the value; a masked value reads "Masked" and cannot be filtered on, with the reason. `j` and `k` step through
 * the rows, Escape closes it and returns focus to where it was.
 */
export function Inspector({
  row,
  onClose,
  onStep,
  onAction,
  onAddColumn,
}: Readonly<{
  row: SearchRow;
  onClose: () => void;
  /** +1 for the next row, -1 for the previous one. */
  onStep: (delta: 1 | -1) => void;
  onAction: (action: ValueAction) => void;
  onAddColumn?: (name: string) => void;
}>) {
  const entries = useMemo(() => entriesOf(row), [row]);
  const body = useMemo(() => bodyView(row), [row]);
  const bytes = useMemo(() => new TextEncoder().encode(row.body ?? ''), [row.body]);
  const json = useMemo(() => JSON.stringify(row, null, 2), [row]);
  // Where focus was when the inspector opened, which is the grid's row: Escape and Close return there.
  const origin = useRef<Element | null>(null);
  useEffect(() => {
    origin.current = document.activeElement;
  }, []);

  const close = () => {
    onClose();
    const back = origin.current;
    if (back instanceof HTMLElement && back.isConnected) back.focus({ preventScroll: true });
  };

  const region = useRef<HTMLElement>(null);
  useKeysWithin(region, (e) => {
    const target = e.target as HTMLElement;
    if (e.key === 'Escape') {
      // A menu or popover inside closes on its own Escape first.
      if (e.defaultPrevented) return;
      e.stopImmediatePropagation();
      close();
      return;
    }
    if (target.closest('input, textarea, [contenteditable="true"], [role="menu"]')) return;
    if (e.ctrlKey || e.metaKey || e.altKey) return;
    if (e.key === 'j') onStep(1);
    else if (e.key === 'k') onStep(-1);
  });

  // A reader finds a message by where it is and what the application calls it, never by the broker's internal number.
  const tail = subscriptionLabel(row.subscription ?? '');
  const named = row.correlationId || row.ext?.kafka?.key || `#${row.messageId}`;
  // An application id can be as long as a body line; the title keeps its start, and the header below holds the rest.
  const label = named.length > 28 ? `${named.slice(0, 28)}…` : named;
  const title = [row.clusterName, tail, label].filter(Boolean).join(', ');

  const header: DescriptionItem[] = [
    { term: 'Subscription', value: row.subscription ?? '' },
    { term: 'Cluster', value: `${row.clusterName} ${SYSTEM_WORD[row.system]}` },
    { term: 'Node', value: row.nodeName ?? '' },
  ];

  return (
    <aside aria-label={`Message ${row.messageId} on ${row.clusterName}`} ref={region} className={classes.inspector}>
      <Section
        headingLevel={2}
        title={title}
        actions={
          <ActionIcon variant="subtle" size="sm" aria-label="Close message" onClick={close}>
            <IconX size={ICON.md} aria-hidden />
          </ActionIcon>
        }
        actionsBeside
      >
        <DescriptionList items={header} oneLine stacked label="Where it came from" />
        <Group gap="xs" className={classes.actions}>
          <VerifyBlock row={row} />
          <CopyButton value={json}>
            {({ copied, copy }) => (
              <Button size="compact-xs" variant="default" onClick={copy}>
                {copied ? 'Copied' : 'Copy as JSON'}
              </Button>
            )}
          </CopyButton>
        </Group>
        <Tabs defaultValue="body" keepMounted={false}>
          <Tabs.List aria-label="Message parts">
            <Tabs.Tab value="body">Body</Tabs.Tab>
            <Tabs.Tab value="properties">Properties</Tabs.Tab>
            <Tabs.Tab value="headers">Headers</Tabs.Tab>
            <Tabs.Tab value="raw">Raw</Tabs.Tab>
          </Tabs.List>
          <Tabs.Panel value="body" className={classes.panel}>
            {body.note ? (
              <Text size="sm" c="dimmed">
                {body.note}. The Raw tab shows the bytes as they came.
              </Text>
            ) : (
              <BodyCode code={body.code} language={body.language} />
            )}
            <RedactionMarks redactions={redactionsAt(row.redactions ?? [], 'BODY')} />
          </Tabs.Panel>
          <Tabs.Panel value="properties" className={classes.panel}>
            <ListTab entries={entries.properties} empty="This message carries no application properties.">
              {(e) => <ValueRow entry={e} row={row} onAction={onAction} onAddColumn={onAddColumn} />}
            </ListTab>
          </Tabs.Panel>
          <Tabs.Panel value="headers" className={classes.panel}>
            <ListTab entries={entries.headers} empty="This message carries no headers.">
              {(e) => <ValueRow entry={e} row={row} onAction={onAction} />}
            </ListTab>
          </Tabs.Panel>
          <Tabs.Panel value="raw" className={classes.panel}>
            <HexDump bytes={bytes} />
          </Tabs.Panel>
        </Tabs>
      </Section>
    </aside>
  );
}
