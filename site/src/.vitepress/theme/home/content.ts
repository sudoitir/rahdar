// Every string and link of the home page lives here, so copy is reviewed without reading markup.
// House style (art direction section 8): no em or en dashes, no middle dot in display copy.
import { NAME } from '../../brand.ts';

export { NAME };
export const ORDER = '48213';

export const meta = {
  title: NAME + ': one console for Kafka, RabbitMQ and Artemis',
  description:
    'Follow one message across Apache Kafka, RabbitMQ, Apache ActiveMQ Classic and Apache ActiveMQ Artemis, and see what an open-source operations console does at every stop.',
};

export const header = {
  links: [
    { text: 'Guide', href: '/guide/quickstart' },
    { text: 'Reference', href: '/reference/architecture' },
    { text: 'GitHub', href: 'https://github.com/sudoitir/rahdar' },
  ],
  install: 'Install',
  skip: 'Skip to install',
};

export const hero = {
  eyebrow: 'Open source, Apache-2.0',
  lines: ['One message.', 'Three brokers.', 'Follow it.'],
  lead:
    NAME + ' is an operations console for Apache Kafka®, RabbitMQ, Apache ActiveMQ® Classic and Apache ActiveMQ® Artemis. Every cluster in one estate. Every number says how sure it is. Nothing destructive runs before you have seen what it will do, and an AI assistant waits at the same approval gate as you.',
  follow: 'Follow order ' + ORDER,
  install: 'Install it',
  screens: 'See the real screens',
  caption: 'Made-up names. Real behaviour.',
  captionFull: 'The clusters, names and numbers in this story are made up. The behaviour is not.',
  support: [
    'Apache Kafka® 2.1+',
    'RabbitMQ 3.13+',
    'Apache ActiveMQ® Classic 5.18+',
    'Apache ActiveMQ® Artemis 2.33.0+',
  ],
  waypoints: ['Kafka', 'RabbitMQ', 'Artemis'],
  sr: 'Order ' + ORDER + ' waits at checkout. The road ahead has three stops: Kafka, RabbitMQ and Artemis.',
};

export const illustration = 'An illustration, drawn in the page.';

export const s2 = {
  sign: ['Stop 1', 'Kafka, events'],
  headline: 'It lands on partition 4, offset 81,204,116.',
  body: 'Browse a topic by partition, offset or time. ' + NAME + ' reads without joining a consumer group, so looking changes nothing.',
  link: { text: 'Kafka in ' + NAME, href: '/guide/kafka' },
  caption: 'Records on orders, partition 4',
  cols: ['Offset', 'Key', 'Time'],
  rows: [
    ['81,204,114', '48207', '01:58:51'],
    ['81,204,115', '48211', '01:58:52'],
    ['81,204,116', ORDER, '01:58:52'],
  ],
  topic: 'orders',
  partition: 'Partition 4',
  sr: 'Order ' + ORDER + ' lands on partition 4 of orders, at offset 81,204,116.',
};

export const s3 = {
  headline: 'It is 12,480th in line. Roughly.',
  body: 'Kafka lag is the gap between where a group committed and where the partition ends, read a moment ago. ' + NAME + ' marks it as an estimate and opens it per partition, slowest first.',
  cols: ['Partition', 'Committed', 'End', 'Lag'],
  row: ['4', '81,191,637', '81,204,117', '≈ 12,480'],
  updated: 'Updated 4 s ago',
  caption: 'Lag by partition',
  marker: 'fulfilment',
  dotsNote: 'Each dot is about 450 records.',
  unsupported: 'Supported features: moving a message is not one',
  reason: 'A Kafka record is immutable and shared by every reader.',
  aside: 'You cannot jump the queue. The console offers no button for it, and says why.',
  sr: 'Order ' + ORDER + ' waits on partition 4, about 12,480th behind the group fulfilment.',
};

export const s4 = {
  sign: ['Stop 2', 'RabbitMQ, dispatch'],
  headline: 'One node is out of disk. Every publisher waits.',
  body: 'A memory or disk alarm on any node blocks every publisher in the cluster. ' + NAME + ' shows the alarm as that node’s state, names the node and rates the cluster critical. A figure the broker does not report reads “Not reported”, never 0.',
  honest: 'Freeing the disk happens in your deployment. ' + NAME + ' tells you which disk, so you stop looking at the other two.',
  link: { text: 'RabbitMQ in ' + NAME, href: '/guide/rabbitmq' },
  nodes: [
    { name: 'rabbit@dispatch-1', state: 'Running', extra: 'Memory: Not reported' },
    { name: 'rabbit@dispatch-2', state: 'Disk alarm', alarm: true },
    { name: 'rabbit@dispatch-3', state: 'Running' },
  ],
  exchange: 'shipments',
  blocked: 'Blocked',
  raised: 'Alarm raised',
  cleared: 'Alarm cleared',
  sr: 'Node rabbit@dispatch-2 has a disk alarm, and every publisher on the exchange shipments waits until it clears.',
};

export const s5 = {
  sign: ['Stop 3', 'Artemis, quotes-ha'],
  headline: 'It asked a question. Nothing came back.',
  body: 'On an address you trace, ' + NAME + ' matches each request to its reply and shows which are in flight, stuck or unanswered, against the timeout you declared. Flow draws the path the message took and who is supposed to answer.',
  trace: { id: ORDER, status: 'Unanswered', expected: 'expected within 2 s' },
  traceCaption: 'Matched exactly because capture is on for this address. Without capture, flows are rebuilt from broker notifications and sampled browsing, and the page says so.',
  timer: '2 s',
  timerDone: '2 s, no reply',
  backlog: '413 waiting, oldest from 01:12',
  backlogAside: 'The other 412 predate the order. Nobody was looking.',
  pair: [
    { name: 'artemis-a', role: 'Backup' },
    { name: 'artemis-b', role: 'Live' },
  ],
  pairCaption: 'Asked of each node, never read from configuration.',
  links: [
    { text: 'Flow', href: '/guide/flow' },
    { text: 'Message capture', href: '/guide/message-capture' },
  ],
  flow: { from: 'shipping', tag: 'QUOTE.REQUEST', box: 'QUOTE.REQUEST', to: 'quote-service' },
  sr: 'Order ' + ORDER + ' waits as 413th in QUOTE.REQUEST on artemis-b. The question got no reply within 2 seconds.',
};

export const s6 = {
  headline: 'Ask for it by name.',
  query: ['SELECT * FROM "QUOTE.*"', "WHERE props.orderId = '" + ORDER + "'", 'LIMIT 50'],
  cost: 'Pushdown: the broker filters. No scan.',
  result: ['QUOTE.REQUEST', 'artemis-b', '1 row'],
  body: 'Read-only SQL over live messages. A header or property predicate becomes a broker selector. A body predicate is a scan, and the cost line tells you which before the query runs. A query over the ceiling is refused with its estimate, not quietly truncated.',
  link: { text: 'SQL console', href: '/guide/sql-console' },
  sr: 'One query finds order ' + ORDER + ' in QUOTE.REQUEST on artemis-b, and the cost line says the broker filtered it.',
};

export const s7 = {
  headline: 'Nothing is deleted until you have seen what goes.',
  selector: 'replay = true',
  selectorLabel: 'Selector',
  previewTitle: 'Dry run: delete from QUOTE.REQUEST',
  preview: [
    ['≈ 412 messages match', 'on artemis-b'],
    ['Order ' + ORDER + ' does not match', ''],
    ['Nothing has run yet.', ''],
  ],
  footnote: 'The count is the broker’s, at this moment. This cannot be undone.',
  hold: 'Hold to delete 412 messages',
  hint: 'Press and hold. Space or Enter works too.',
  holding: 'Keep holding…',
  released: 'Released. Nothing ran.',
  done: 'Succeeded: 412 deleted on artemis-b',
  body: 'Every destructive call can run as a dry run that states its reach. Deleting is confirmed by holding a button that names the count. Where the approval gate is on, a second person approves, and you cannot approve your own request.',
  skipped: 'Still 413th in QUOTE.REQUEST. You did not hold.',
  goBack: 'Go back and hold',
  readout: (ms: number) => (ms / 1000).toFixed(1) + ' s of 1.5 s',
  answered: ORDER + ', Answered, 184 ms',
  audit: {
    caption: 'The audit row is written before the broker call and updated with the outcome. A crash in between still leaves a record that it was tried.',
    cols: ['When', 'Who', 'What', 'Where', 'Outcome'],
    empty: 'No actions yet.',
    rows: [
      ['03:14:02', 'you', 'Delete by selector, dry run', 'quotes-ha', '≈ 412 matched, nothing ran'],
      ['03:14:09', 'you', 'Delete by selector', 'quotes-ha, artemis-b', 'Recorded, then Succeeded: 412 deleted'],
    ],
    outside: ['03:14:10', 'quote-service', 'Answered order ' + ORDER, '', 'Not ' + NAME + '’s to record. It is in the trace.'],
  },
  pill: 'quote-service',
  sr: 'Order ' + ORDER + ' waits behind 412 replayed requests. Holding the button for 1.5 seconds deletes them and lets it through.',
};

export const s8 = {
  pillBefore: 'Order ' + ORDER,
  pillAfter: 'Order ' + ORDER + ', delivered to warehouse',
  pillSkipped: 'Order ' + ORDER + ', still waiting in QUOTE.REQUEST',
  pill: 'warehouse',
  headline: 'That was one message. You have a few billion.',
  body: 'The Dashboard is the first page. It lists what needs someone now, across every cluster and system you may see. Each total says whether it is exact or an estimate, and why. A cluster that could not be read is named, and its figures read “Unavailable”, never 0. Opening it sends nothing to a broker.',
  callouts: [
    // Percent of the frame, measured on the Dashboard capture (1600 x 1000): the Needs attention table, the Backlog
    // tile with its estimate text, and Nodes reachable. Re-measure all three when the capture is replaced.
    { n: 1, x: 47, y: 26, text: 'Needs attention: what needs someone now, across every cluster you may see' },
    { n: 2, x: 51, y: 56, text: 'Backlog is marked as an estimate, and the link under it says why' },
    { n: 3, x: 39.5, y: 56, text: 'Nodes reachable 11 of 12: a node that did not answer is counted, not hidden' },
  ],
  link: { text: 'The Dashboard', href: '/guide/dashboard' },
  shot: {
    id: 'dashboard',
    alt: 'The ' + NAME + ' Dashboard: a Needs attention table of what needs someone now, seven tiles of totals with Backlog marked as an estimate, and Nodes reachable 11 of 12.',
  },
};

export const s9 = {
  headline: 'An assistant can drive it. Same grants, same gate.',
  body: NAME + ' is an MCP server. A key never exceeds its owner’s rights, and every call lands in the same audit trail, reads included. A change is a dry run until it is confirmed with the resource’s own name. Where the approval gate is on, it waits for a person.',
  link: { text: 'The MCP server', href: '/guide/mcp' },
  returns: 'returns',
  transcript: [
    { call: 'diagnose quotes-ha, QUOTE.REQUEST', result: '413 waiting, 1 consumer, oldest from 01:12' },
    { call: 'message_action delete, dry run', result: '≈ 412 match on artemis-b. Nothing ran.' },
    { call: 'message_action delete, confirm QUOTE.REQUEST', result: 'Waiting for a person.', held: 'Held for approval' },
  ],
};

export const screens = {
  headline: 'Nothing above was staged, except the order.',
  caption: 'Captured from a running estate with traffic.',
  tabs: [
    { id: 'dashboard', label: 'Dashboard', note: 'What needs someone now, then the totals, each exact or estimated.', alt: 'The Dashboard: a Needs attention table, seven tiles of totals with the Backlog tile marked as an estimate, and the throughput and backlog charts.' },
    { id: 'dashboard-trends', label: 'Over time', note: 'Throughput and backlog across every cluster, with the clusters each covers.', alt: 'The Dashboard’s Over time panels: messages added and acknowledged per second and the backlog over 15 minutes, each naming how many clusters it covers.' },
    { id: 'offset-reset', label: 'Offset reset', note: 'The preview of an offset reset, per partition.', alt: 'The preview of a Kafka offset reset, stating how many records each partition would skip or reread.' },
    { id: 'dead-letters', label: 'Dead letters', note: 'Records re-driven to the topics they came from, previewed first.', alt: 'The re-drive preview of a Kafka dead-letter topic: the records going back per topic, the ones that stay, and a warning to acknowledge.' },
    { id: 'artemis-topology', label: 'Artemis topology', note: 'Live and backup pairs, with roles asked of each node.', alt: 'The topology of an Artemis cluster: three live and backup pairs, one backup unreachable with the reason.' },
    { id: 'flow', label: 'Flow', note: 'Who produces to what, how it routes, and who consumes it.', alt: 'The Flow page of an Artemis cluster: totals across every path and the graph of destinations and the subscriptions they route to.' },
  ],
};

export const systems = {
  headline: 'Four systems, in their own words.',
  items: [
    {
      name: 'Apache Kafka®',
      version: '2.1 and later, KRaft and ZooKeeper mode',
      body: 'Groups and lag per partition, offset reset with a preview, topic configuration with the source of each value, ACLs, transactions, brokers by rack.',
      links: [{ text: 'Kafka guide', href: '/guide/kafka' }, { text: 'Supported versions', href: '/guide/supported-versions' }],
    },
    {
      name: 'RabbitMQ',
      version: '3.13 and later, 4.x tested',
      body: 'Nodes with their alarms and partitions, virtual hosts, bindings, policies with the queues they match, shovels and federation, classic, quorum and stream queues.',
      links: [{ text: 'RabbitMQ guide', href: '/guide/rabbitmq' }, { text: 'Supported versions', href: '/guide/supported-versions' }],
    },
    {
      name: 'Apache ActiveMQ® Classic',
      version: '5.18 and later, 6.x tested',
      body: 'A single broker or a shared-store pair, destinations, messages, dead letters, store and memory alerts, and moving a backlog to Artemis.',
      links: [{ text: 'ActiveMQ Classic guide', href: '/guide/activemq' }, { text: 'Supported versions', href: '/guide/supported-versions' }],
    },
    {
      name: 'Apache ActiveMQ® Artemis',
      version: '2.33.0 and later',
      body: 'Live and backup pairs, Flow, the SQL console, request-reply tracing, broker configuration with drift per node, setup review.',
      links: [{ text: 'Flow', href: '/guide/flow' }, { text: 'Supported versions', href: '/guide/supported-versions' }],
    },
  ],
  openbroker: { before: NAME + ' talks to brokers through ', link: 'OpenBroker', href: 'https://github.com/sudoitir/openbroker', after: ', an open-source SDK with a driver per system.' },
};

export const rules = {
  headline: 'Four rules that hold everywhere.',
  items: [
    { title: 'Easy on the broker', body: 'Batched reads, tiered polling, a rate limit per node. ' + NAME + ' must never be the reason a broker falls over.' },
    { title: 'A preview before anything destructive', body: 'A dry run states the reach. A hold confirms it.' },
    { title: 'State from the brokers, not from config', body: 'Who is live is asked of the live nodes, on every poll.' },
    { title: 'Only what your cluster can do', body: 'The rest is listed under Supported features, with the reason and what would enable it.' },
  ],
};

export const no = {
  headline: 'The short list of no.',
  groups: [
    {
      title: 'Numbers and controls',
      items: [
        ['It will not show 0', ' for a number it could not read.'],
        ['It will not offer what your cluster cannot do.', ' Supported features lists it, with the reason.'],
      ],
    },
    {
      title: 'Brokers',
      items: [
        ['It will not move or delete one Kafka record.', ' A record is immutable and shared by every reader.'],
        ['It will not reset a consumer group', ' that still has members.'],
        ['It will not browse a classic or quorum queue on RabbitMQ.', ' Reading would take the messages from their consumers.'],
        ['It will not estimate a backlog for a RabbitMQ stream.', ' A stream has none.'],
        ['It will not tell apart a RabbitMQ resource', ' recreated with the same configuration. The confirmation says so.'],
        ['It will not truncate a query that is too large.', ' It refuses, with the estimate.'],
      ],
    },
    {
      title: 'Your deployment',
      items: [
        ['It will not free your disk, restart your consumers,', ' or start, stop or host your brokers.'],
        ['It will not ask you to recreate its database.', ' An upgrade changes it in place and keeps your data.'],
      ],
    },
  ],
};

export const also = {
  lead: 'Also there: ',
  links: [
    { text: 'hanging transactions and offset reset', href: '/guide/kafka' },
    { text: 'broker configuration', href: '/guide/broker-configuration' },
    { text: 'setup review', href: '/guide/setup-review' },
    { text: 'alert delivery', href: '/guide/alert-delivery' },
    { text: 'teams and permissions', href: '/guide/teams-and-permissions' },
    { text: 'OIDC', href: '/guide/configuration' },
    { text: 'plugins', href: '/guide/plugins' },
    { text: 'the API', href: '/guide/api' },
    { text: 'signed releases', href: '/guide/verify-releases' },
  ],
};

export const close = {
  headline: 'Put your own clusters on the road.',
  trust: { text: 'Signed images, attested on GitHub. OpenSSF Scorecard. Apache-2.0.', href: '/guide/verify-releases' },
  tryLead: 'Look around first: one command starts ' + NAME + ' with sample Kafka, RabbitMQ and Artemis brokers, and prints how to sign in.',
  tryNeeds: 'Docker with Compose 2.23.1 or later, about 3 GB of memory and a 900 MB download. It keeps nothing.',
  lead: 'To install it: ' + NAME + ' and its Postgres, from the published image. Your brokers stay as they are: you register them in the UI, and nothing here starts one.',
  copy: 'Copy',
  copied: 'Copied',
  after: 'Open http://localhost:8080 and sign in as admin. The password is printed once. You choose your own at the first sign-in and set up two-step verification.',
  size: 'Minimum 2 vCPU and 2 GB for ' + NAME + ', the same for PostgreSQL.',
  star: 'Star on GitHub',
  quickstart: { text: 'Quickstart, step by step', href: '/guide/quickstart' },
  again: 'Follow it again',
  skipped: 'Order ' + ORDER + ' is still waiting.',
  skippedLink: 'Go back and hold.',
};

export const footer = {
  links: [
    { text: 'Docs', href: '/guide/' },
    { text: 'GitHub', href: 'https://github.com/sudoitir/rahdar' },
    { text: 'Releases', href: 'https://github.com/sudoitir/rahdar/releases' },
    { text: 'Verify releases', href: '/guide/verify-releases' },
    { text: 'Licence (Apache-2.0)', href: 'https://github.com/sudoitir/rahdar/blob/main/LICENSE' },
  ],
  marks: [
    'Apache Kafka, Apache ActiveMQ and Apache ActiveMQ Artemis are trademarks of the Apache Software Foundation. ' + NAME + ' is an independent project. It is not produced by, endorsed by, or affiliated with the Apache Software Foundation. References to “Kafka” and “Artemis” in this project describe the brokers that ' + NAME + ' manages, as nominative use under trademark law.',
    'RabbitMQ is a trademark of its owner. ' + NAME + ' is not affiliated with or endorsed by it. References to “RabbitMQ” in this project describe the broker that ' + NAME + ' manages, as nominative use under trademark law.',
  ],
  name: 'Rahdar is Persian for road-keeper.',
  last: 'Illustrations are drawn in the page. Screenshots are captured from a running estate.',
};
