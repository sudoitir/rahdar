import { IconAlertTriangle } from '@tabler/icons-react';
import { FEATURE } from '../../kernel/clusterFeatureIds.ts';
import { createRoute } from '@tanstack/react-router';

import { CONTRACT, defineFeature } from '../../kernel/feature.ts';
import { clusterRoute } from '../../kernel/routing/roots.ts';
import { lazyFeatureView } from '../../kernel/routing/lazy.tsx';
import { browseAddress } from './partitionBrowse.ts';
import {
  BrowseSubscriptionMessages,
  CopyMessage,
  DeleteMessage,
  EditAndSendAgain,
  MoveMessage,
  OpenMessage,
  RetryMessage,
} from './rowActions.tsx';

/** Message-browse navigable state (ADR-0021). Selection stays ephemeral (D10), not in the URL. */
export interface MessagesSearch {
  node?: string;
  filter?: string;
  page?: number;
  /** The message whose detail is open — so a link to one message opens it. */
  message?: string;
  /** The partition of the open record, when the offset alone does not name it. */
  messagePartition?: number;
  /** A focused partition. Absent reads every partition. */
  partition?: number;
  from?: 'earliest' | 'latest' | 'offset' | 'time';
  value?: string;
  /** Per-partition continuation of a merged page, {@code partition:offset} pairs. */
  at?: string;
  /** The record open beside the list: its position, after its partition on a log, `3:184474`. */
  record?: string;
  /** The pane beside the list was closed. */
  pane?: 'closed';
  /** Smaller pages than the usual one, for a queue whose messages do not fit it. */
  size?: number;
  /** Follow the topic live from its end. */
  follow?: true;
}

/** The longest message id the address keeps; a longer one is not an id. */
const MAX_MESSAGE_ID = 512;

function validateMessagesSearch(raw: Record<string, unknown>): MessagesSearch {
  const out: MessagesSearch = {};
  if (typeof raw.node === 'string' && raw.node) out.node = raw.node;
  if (typeof raw.filter === 'string' && raw.filter) out.filter = raw.filter;
  // A message id is opaque, as its system gives it: Artemis a number, ActiveMQ Classic `ID:host-1234-1:1:1:1:7`.
  // Router search parsing may hand back a number for a numeric one.
  const message = typeof raw.message === 'number' ? String(raw.message) : raw.message;
  if (typeof message === 'string' && message !== '' && message.length <= MAX_MESSAGE_ID) out.message = message;
  const record = typeof raw.record === 'number' ? String(raw.record) : raw.record;
  if (typeof record === 'string' && record !== '' && record.length <= MAX_MESSAGE_ID) out.record = record;
  if (raw.pane === 'closed') out.pane = 'closed';
  const size = Number(raw.size);
  if (Number.isInteger(size) && size > 0 && size < 200) out.size = size;
  const page = Number(raw.page);
  if (Number.isFinite(page) && page > 1) out.page = Math.floor(page);
  const browse = browseAddress(raw);
  if (browse.partition !== undefined) out.partition = browse.partition;
  if (browse.from) out.from = browse.from;
  if (browse.value) out.value = browse.value;
  if (browse.at) out.at = browse.at;
  if (browse.messagePartition !== undefined) out.messagePartition = browse.messagePartition;
  if (raw.follow === true || raw.follow === 'true') out.follow = true;
  return out;
}

const messagesRoute = createRoute({
  getParentRoute: () => clusterRoute,
  path: 'subscriptions/$subscriptionName/messages',
  component: lazyFeatureView('messages', () => import('./MessagesView.tsx'), 'MessagesView'),
  validateSearch: validateMessagesSearch,
});

/** The dead-letter view's navigable state: which kind of naming to show (ADR-0021). Absent reads every row. */
export interface DeadLettersSearch {
  /** The subscription open beside the list, after its destination: `DLQ/DLQ.orders`. */
  open?: string;
  source?: 'broker' | 'operator' | 'rule';
}

const SOURCES: readonly string[] = ['broker', 'operator', 'rule'];

function validateDeadLettersSearch(raw: Record<string, unknown>): DeadLettersSearch {
  const open = typeof raw.open === 'string' && raw.open !== '' ? { open: raw.open } : {};
  return typeof raw.source === 'string' && SOURCES.includes(raw.source)
    ? { ...open, source: raw.source as DeadLettersSearch['source'] }
    : open;
}

const deadLettersRoute = createRoute({
  getParentRoute: () => clusterRoute,
  path: 'dead-letters',
  component: lazyFeatureView('messages', () => import('./DeadLettersView.tsx'), 'DeadLettersView', FEATURE.deadLetters),
  validateSearch: validateDeadLettersSearch,
});

/** Browsing, sending, moving and deleting messages, and the dead-letter view. */
export const messagesFeature = defineFeature({
  contract: CONTRACT,
  id: 'messages',
  routes: { cluster: [messagesRoute, deadLettersRoute] },
  nav: [
    {
      group: 'messaging',
      order: 20,
      label: 'Dead letters',
      icon: IconAlertTriangle,
      path: 'dead-letters',
      keeps: ['source'],
      feature: FEATURE.deadLetters,
      hotkey: 'd',
      permission: 'message:read',
    },
  ],
  slots: {
    'subscription.actions': [
      { id: 'messages.browse', order: 20, section: 'open', Component: BrowseSubscriptionMessages },
    ],
    'message.actions': [
      { id: 'messages.open', order: 10, section: 'open', Component: OpenMessage },
      { id: 'messages.copy', order: 10, section: 'copy', Component: CopyMessage },
      { id: 'messages.resend', order: 5, section: 'operate', Component: EditAndSendAgain },
      { id: 'messages.move', order: 10, section: 'operate', Component: MoveMessage },
      { id: 'messages.retry', order: 20, section: 'operate', Component: RetryMessage },
      { id: 'messages.delete', order: 10, section: 'destroy', Component: DeleteMessage },
    ],
  },
});
