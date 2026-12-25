import type { Trait } from './api.ts';

/**
 * What an operator calls each operation the gate knows. The server lists the types and not words for them, so the words
 * are here; a type without an entry, such as a plugin's, reads as its own name in words.
 */
const AREAS = {
  messages: 'Messages',
  subscriptions: 'Queues and subscriptions',
  destinations: 'Topics and addresses',
  kafka: 'Kafka',
  broker: 'Broker settings',
  clusters: 'Clusters and environments',
  access: 'Users and access',
  alerts: 'Alerts',
  data: 'Settings and masking',
  plugins: 'Plugins',
  approvals: 'Approvals',
  audit: 'Audit trail',
} as const;

type Area = keyof typeof AREAS;

const WORDS: Readonly<Record<Area, Readonly<Record<string, string>>>> = {
  messages: {
    'subscription.purge': 'Purge a queue or subscription',
    'subscription.purge-log': 'Purge the records of a group',
    'destination.truncate': 'Truncate a topic',
    'message.delete': 'Delete messages',
    'message.expire': 'Expire messages',
    'message.move': 'Move messages',
    'message.retry': 'Retry messages',
    'message.send': 'Send a message',
    'message.produce': 'Produce a record',
    'transfer.execute': 'Move messages to another cluster',
    'transfer.return': 'Return moved messages',
    'transfer.return-orphan': 'Return messages left by a move',
    'bulk.execute': 'Run a bulk action',
    'message-index.create': 'Start storing messages for search',
    'message-index.update': 'Change what is stored for search',
    'message-index.delete': 'Delete the messages stored for search',
  },
  subscriptions: {
    'subscription.create': 'Create a queue or subscription',
    'subscription.update': 'Change a queue or subscription',
    'subscription.delete': 'Delete a queue or subscription',
    'subscription.pause': 'Pause a queue or subscription',
    'subscription.resume': 'Resume a queue or subscription',
    'subscription.reset-counters': 'Reset counters',
    'subscription.seek': 'Reset the offsets of a group',
    'connection.close': 'Close connections',
    'dead-letter-mapping.change': 'Change where dead letters go',
    'dead-letter-exclusion.change': 'List or hide a dead-letter topic',
    'dead-letter-rule.change': 'Change a dead-letter naming rule',
    'request-reply-expectation.create': 'Start tracing requests',
    'request-reply-expectation.update': 'Change request tracing',
    'request-reply-expectation.delete': 'Stop tracing requests',
  },
  destinations: {
    'destination.create': 'Create a topic',
    'destination.create-address': 'Create an address',
    'destination.delete': 'Delete an address',
    'kafka.topic.delete': 'Delete a topic',
    'destination.update-config': 'Change the settings of a topic',
    'destination.increase-partitions': 'Add partitions',
    'artemis.divert.create': 'Create a divert',
    'artemis.divert.delete': 'Delete a divert',
    'schema.write': 'Change a schema',
    'schema.binding': 'Bind a topic to a schema',
  },
  kafka: {
    'kafka.group.delete': 'Delete a consumer group',
    'kafka.client-quota.change': 'Change a client quota',
    'kafka.connector.change': 'Change a connector',
    'kafka.connector.control': 'Pause, resume or restart a connector',
    'kafka.partition.reassign': 'Move replicas',
    'kafka.partition.cancel-reassignment': 'Cancel replica moves',
    'kafka.partition.elect': 'Elect preferred leaders',
    'transaction.abort': 'Abort a transaction',
    'transaction.abort-hanging': 'Abort a hanging transaction',
    'access-rule.change': 'Change ACLs',
  },
  broker: {
    'broker.update-config': 'Change the settings of a broker',
    'artemis.configuration.apply': 'Apply a broker configuration',
    'artemis.configuration.declare': 'Edit a broker configuration',
    'artemis.configuration.set-mode': 'Change how a configuration is applied',
    'artemis.bridge-credential.set': 'Store the sign-in of a bridge',
    'artemis.bridge-credential.forget': 'Forget the sign-in of a bridge',
    'setup-risk.accept': 'Accept a setup risk',
    'setup-risk.revoke': 'Stop accepting a setup risk',
  },
  clusters: {
    'cluster.register': 'Register a cluster',
    'cluster.update': 'Change the connection of a cluster',
    'cluster.node-override': 'Change the address of a node',
    'cluster.assign-environment': 'Move a cluster to another environment',
    'cluster.delete': 'Remove a cluster',
    'environment.create': 'Create an environment',
    'environment.update': 'Change an environment',
    'environment.delete': 'Delete an environment',
    'certificate.create': 'Add a certificate',
    'certificate.replace': 'Replace a certificate',
    'certificate.delete': 'Delete a certificate',
  },
  access: {
    'user.create': 'Create a user',
    'user.enable': 'Enable a user',
    'user.disable': 'Disable a user',
    'user.unlock': 'Unlock a user',
    'user.grant': 'Grant a role to a user',
    'user.revoke': 'Revoke a role from a user',
    'user.reset-second-factors': 'Reset second factors',
    'role.create': 'Create a role',
    'role.update': 'Change a role',
    'role.delete': 'Delete a role',
    'default-role.set': 'Set the default role',
    'group-mapping.create': 'Map a group to a role',
    'group-mapping.delete': 'Remove a group mapping',
    'team.create': 'Create a team',
    'team.rename': 'Rename a team',
    'team.delete': 'Delete a team',
    'team.member.add': 'Add a team member',
    'team.member.remove': 'Remove a team member',
    'team.member.role': 'Change the role of a team member',
    'team.pattern.add': 'Give a team resources',
    'team.pattern.remove': 'Take resources from a team',
    'team.share.add': 'Share between teams',
    'team.share.remove': 'Stop sharing between teams',
    'token.create': 'Create an API key',
    'token.rotate-service': 'Rotate an API key of a service account',
    'service-account.create': 'Create a service account',
  },
  alerts: {
    'alert-rule.create': 'Create an alert rule',
    'alert-rule.update': 'Change an alert rule',
    'alert-rule.delete': 'Delete an alert rule',
    'maintenance.start': 'Start maintenance',
    'notification-channel.create': 'Create a notification channel',
    'notification-channel.update': 'Change a notification channel',
    'notification-channel.delete': 'Delete a notification channel',
  },
  data: {
    'settings.apply': 'Change settings',
    'secrets.rotate': 'Rotate encryption keys',
    'masking-rule.create': 'Create a masking rule',
    'masking-rule.update': 'Change a masking rule',
    'masking-rule.delete': 'Delete a masking rule',
    'masking-finding.decide': 'Decide a classification finding',
  },
  plugins: {
    'plugin.activate-upload': 'Install or update a plugin',
    'plugin.enable': 'Enable a plugin',
    'plugin.disable': 'Disable a plugin',
    'plugin.rollback': 'Roll a plugin back',
    'plugin.uninstall': 'Uninstall a plugin',
    'plugin.purge': 'Delete the data of a plugin',
    'plugin.license.put': 'Upload a plugin license',
    'plugin.license.delete': 'Remove a plugin license',
    'plugin.installer.add': 'Allow somebody to install plugins',
    'plugin.installer.remove': 'Stop somebody installing plugins',
    'plugin.trust-key.add': 'Trust a signing key',
    'plugin.trust-key.remove': 'Stop trusting a signing key',
    'plugin.trust-policy.set': 'Change which plugins are trusted',
  },
  approvals: {
    'approval-policy.create': 'Create an approval policy',
    'approval-policy.update': 'Change an approval policy',
    'approval-policy.delete': 'Delete an approval policy',
  },
  audit: { 'legal-hold.release': 'Release a legal hold' },
};

/** They only take access away or lift a block, and always run at once: the server refuses a policy that names one. */
const NEVER_HELD = new Set(['cluster.check-features', 'token.revoke-any', 'user.session.end', 'user.session.end-all']);

const KNOWN = new Map(
  Object.entries(WORDS).flatMap(([area, words]) =>
    Object.entries(words).map(([type, label]) => [type, { area: AREAS[area as Area] as string, label }] as const),
  ),
);

const sentence = (text: string) => {
  const words = text.replaceAll(/[-_.:]+/g, ' ').trim();
  return words.charAt(0).toUpperCase() + words.slice(1);
};

/** What the types of one stem are about, where the stem itself does not say it. */
const STEMS: Readonly<Record<string, string>> = {
  artemis: 'Artemis',
  kafka: 'Kafka',
  'request-reply-expectation': 'request tracing',
  'message-index': 'message search',
};

/** The kinds the server says each action is, where it does not depend on the request; an area's own, or an action's. */
const KINDS_OF: Readonly<Record<Area, readonly Trait[]>> = {
  messages: ['DESTRUCTIVE'],
  subscriptions: ['SETTINGS'],
  destinations: ['DESTRUCTIVE'],
  kafka: ['DESTRUCTIVE'],
  broker: ['SETTINGS'],
  clusters: ['ACCESS_CONTROL'],
  access: ['ACCESS_CONTROL'],
  alerts: ['SETTINGS'],
  data: ['SETTINGS'],
  plugins: ['ACCESS_CONTROL', 'DESTRUCTIVE'],
  approvals: ['GATE_INTEGRITY', 'ACCESS_CONTROL'],
  audit: ['DESTRUCTIVE', 'GATE_INTEGRITY'],
};
const KINDS_OF_ACTION: Readonly<Record<string, readonly Trait[]>> = {
  'message.send': [],
  'message.produce': [],
  'bulk.execute': ['BULK', 'DESTRUCTIVE'],
  'message-index.create': ['SETTINGS'],
  'message-index.update': ['SETTINGS'],
  'message-index.delete': ['SETTINGS'],
  'subscription.create': [],
  'subscription.update': [],
  'subscription.resume': [],
  'subscription.reset-counters': [],
  'subscription.delete': ['DESTRUCTIVE'],
  'subscription.pause': ['DESTRUCTIVE'],
  'subscription.seek': ['DESTRUCTIVE'],
  'connection.close': ['DESTRUCTIVE'],
  'request-reply-expectation.delete': ['SETTINGS', 'DESTRUCTIVE'],
  'destination.create-address': [],
  'artemis.divert.create': [],
  'broker.update-config': ['DESTRUCTIVE'],
  'artemis.bridge-credential.forget': ['SETTINGS', 'DESTRUCTIVE'],
  'cluster.delete': ['ACCESS_CONTROL', 'DESTRUCTIVE'],
  'environment.delete': ['ACCESS_CONTROL', 'DESTRUCTIVE'],
  'certificate.delete': ['ACCESS_CONTROL', 'DESTRUCTIVE'],
};

/** Whether an action is made on a cluster, for the whole installation, or on either. */
export type Reach = 'cluster' | 'installation' | 'either';
const REACH_OF: Readonly<Record<Area, Reach>> = {
  messages: 'cluster',
  subscriptions: 'cluster',
  destinations: 'cluster',
  kafka: 'cluster',
  broker: 'cluster',
  clusters: 'installation',
  access: 'installation',
  alerts: 'either',
  data: 'installation',
  plugins: 'installation',
  approvals: 'installation',
  audit: 'installation',
};
const REACH_OF_ACTION: Readonly<Record<string, Reach>> = {
  'cluster.register': 'cluster',
  'cluster.update': 'cluster',
  'cluster.node-override': 'cluster',
  'cluster.assign-environment': 'cluster',
  'cluster.delete': 'cluster',
  'notification-channel.create': 'installation',
  'notification-channel.update': 'installation',
  'notification-channel.delete': 'installation',
};

export interface Action {
  type: string;
  kinds: readonly Trait[];
  reach: Reach;
}

const ACTIONS: readonly Action[] = Object.entries(WORDS).flatMap(([area, words]) =>
  Object.keys(words).map((type) => ({
    type,
    kinds: KINDS_OF_ACTION[type] ?? KINDS_OF[area as Area],
    reach: REACH_OF_ACTION[type] ?? REACH_OF[area as Area],
  })),
);

/** What a policy's action, or all that start alike, stands for. Of one that is not known here no kind is known either. */
export function actionsNamed(pattern: string): Action[] {
  const known = ACTIONS.filter(({ type }) => covers(pattern, type));
  return known.length > 0 ? known : [{ type: pattern, kinds: [], reach: 'either' }];
}

/** The part of a type before its first dot, or a plugin's id with the colon that ends it. */
const stemOf = (type: string) => /^[^.:]+[.:]/.exec(type)?.[0];

function entryOf(type: string): { area: string; label: string } {
  const known = KNOWN.get(type);
  if (known) return known;
  const plugin = /^([^:]+):(.+)$/.exec(type);
  if (plugin) return { area: `Plugin ${plugin[1]}`, label: sentence(plugin[2]) };
  return { area: 'Other', label: sentence(type) };
}

/** An exact type, or a prefix that ends in a star, as the server matches it. */
export const covers = (pattern: string, type: string) =>
  pattern.endsWith('*') ? type.startsWith(pattern.slice(0, -1)) : pattern === type;

/** What a policy names, in words: one action, or all that start alike. */
export function actionLabel(pattern: string): string {
  if (!pattern.endsWith('*')) return entryOf(pattern).label;
  const stem = pattern.slice(0, -1);
  if (stem === '') return 'Every action';
  if (stem.endsWith(':')) return `Every action of plugin ${stem.slice(0, -1)}`;
  return `Every ${STEMS[stem.replace(/\.$/, '')] ?? sentence(stem).toLowerCase()} action`;
}

export interface ActionGroup {
  group: string;
  items: { value: string; label: string }[];
}

/**
 * The actions to choose from, by area: those the gate knows here, a way to take all that start alike, and whatever the
 * policy names already, even when the plugin it belonged to is gone.
 */
export function actionGroups(types: readonly string[], chosen: readonly string[]): ActionGroup[] {
  const offered = types.filter((type) => !NEVER_HELD.has(type));
  const groups = new Map<string, ActionGroup['items']>();
  const add = (group: string, value: string) => {
    const items = groups.get(group) ?? [];
    if (!items.some((item) => item.value === value)) items.push({ value, label: actionLabel(value) });
    groups.set(group, items);
  };
  for (const area of Object.values(AREAS)) groups.set(area, []);
  for (const type of offered) add(entryOf(type).area, type);
  const stems = new Map<string, string[]>();
  for (const type of offered) {
    const stem = stemOf(type);
    if (stem) stems.set(stem, [...(stems.get(stem) ?? []), type]);
  }
  for (const [stem, members] of stems) if (members.length > 1) add('Whole groups', `${stem}*`);
  const listed = new Set([...groups.values()].flatMap((items) => items.map((item) => item.value)));
  for (const pattern of chosen) if (!listed.has(pattern)) add('Named by this policy', pattern);
  return [...groups].filter(([, items]) => items.length > 0).map(([group, items]) => ({ group, items }));
}

/** The actions known here that the patterns cover, in words, without those that are never held. */
export function coveredActions(patterns: readonly string[], types: readonly string[]): string[] {
  return types
    .filter((type) => !NEVER_HELD.has(type) && patterns.some((pattern) => covers(pattern, type)))
    .map(actionLabel);
}
