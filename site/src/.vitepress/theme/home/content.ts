// Every string and link of the home page lives here, so copy is reviewed without reading markup.
// House style: no em or en dashes, no middle dot in display copy.
import { NAME } from '../../brand.ts';

export { NAME };

export const meta = {
  title: NAME + ': one console for Kafka, RabbitMQ, ActiveMQ and Artemis',
  description:
    'See what is stuck and why across Apache Kafka, RabbitMQ, Apache ActiveMQ Classic and Apache ActiveMQ Artemis, then fix it with a preview first. Open source.',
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
  headline: 'One console for Kafka, RabbitMQ, ActiveMQ and Artemis.',
  lead: 'See what is stuck and why, across every cluster you run. Then fix it, with a preview first.',
  tryLabel: 'Try it with sample brokers',
  agentLabel: 'Or let your coding agent install it',
  agentNote: 'It asks what you need: a trial, Docker or Kubernetes, a new database or yours.',
  needs: 'Docker, about 3 GB of memory and a 900 MB download. It keeps nothing.',
  copy: 'Copy',
  copied: 'Copied',
  install: 'Install it for your own clusters',
  licence: 'Open source, Apache-2.0',
  shot: {
    id: 'dashboard',
    alt:
      'The Dashboard of ' +
      NAME +
      '. It opens with what is wrong: the node artemis-b2 has not answered for 7 minutes, and 61,218 messages wait in ledger.postings, growing by 143 a second. Below, four clusters on Artemis, Kafka, RabbitMQ and ActiveMQ Classic, each with what arrives, waits and leaves.',
  },
  caption: 'The Dashboard. The app is real, the clusters in it are sample data.',
};

export const cluster = {
  headline: 'Open the cluster in trouble.',
  body: 'What waits on each node, who stopped answering and when, and which queue is growing. Read from five of six nodes, a total says so.',
  link: { text: 'The cluster overview', href: '/guide/cluster-overview' },
  shot: {
    id: 'overview',
    alt:
      'The overview of the Artemis cluster eu-west-artemis: at least 79,896 messages waiting, read from 5 of 6 nodes, with the backlog of each live node, the standby artemis-b2 giving no answer, and the three queues that need someone.',
  },
};

export const hold = {
  headline: 'Nothing is deleted until you have seen what goes.',
  body: 'A dry run states the reach. Holding the button confirms it, and the audit record is written before the broker is called. You can ask for a second person to approve.',
  aside: 'Try it here. This one deletes nothing.',
  previewTitle: 'Dry run: delete from QUOTE.REQUEST',
  preview: [
    ['Selector', "replay = true"],
    ['Matches', '≈ 412 messages on artemis-b'],
    ['Stays', '1 message'],
  ],
  footnote: 'The count is the broker’s, at this moment. This cannot be undone.',
  hold: 'Hold to delete 412 messages',
  hint: 'Press and hold. Space or Enter works too.',
  holding: 'Keep holding…',
  released: 'Released. Nothing ran.',
  done: 'Succeeded: 412 deleted on artemis-b',
  readout: (ms: number) => (ms / 1000).toFixed(1) + ' s of 1.5 s',
};

export const assistant = {
  headline: 'An assistant can drive it. Same rights, same gate.',
  body: NAME + ' is an MCP server. A key never exceeds its owner’s rights, and every call lands in the same audit trail, reads included. Where approval is on, a change waits for a person.',
  link: { text: 'The MCP server', href: '/guide/mcp' },
  returns: 'returns',
  transcript: [
    { call: 'diagnose quotes-ha, QUOTE.REQUEST', result: '413 waiting, 1 consumer, oldest from 01:12' },
    { call: 'message_action delete, dry run', result: '≈ 412 match on artemis-b. Nothing ran.' },
    { call: 'message_action delete, confirm QUOTE.REQUEST', result: 'Waiting for a person', held: true },
  ],
};

export const systems = {
  headline: 'Four systems, in their own words.',
  items: [
    {
      name: 'Apache Kafka®',
      version: '2.1 and later',
      body: 'Groups and lag per partition, offset reset with a preview, topic configuration with the source of each value, ACLs, transactions.',
      href: '/guide/kafka',
    },
    {
      name: 'RabbitMQ',
      version: '3.13 and later',
      body: 'Nodes with their alarms, virtual hosts, bindings, policies with the queues they match, shovels and federation, streams.',
      href: '/guide/rabbitmq',
    },
    {
      name: 'Apache ActiveMQ® Classic',
      version: '5.18 and later',
      body: 'A single broker or a shared-store pair, destinations, messages, dead letters, and moving a backlog to Artemis.',
      href: '/guide/activemq',
    },
    {
      name: 'Apache ActiveMQ® Artemis',
      version: '2.33.0 and later',
      body: 'Live and backup pairs, message flow, request and reply tracing, broker configuration with drift per node.',
      href: '/guide/artemis',
    },
  ],
  readLead: 'On call right now?',
  read: [
    { text: 'Reset offsets safely', href: '/blog/2026-12-reset-kafka-consumer-group-offsets-safely' },
    { text: 'Delete a Kafka topic', href: '/blog/2026-12-delete-kafka-topic-safely' },
    { text: 'Replay dead letters', href: '/blog/2026-12-dead-letter-queues-kafka-rabbitmq-artemis' },
    { text: 'Read consumer lag', href: '/blog/2026-12-kafka-consumer-lag-is-an-estimate' },
  ],
  compareLead: 'Coming from another console?',
  compare: [
    { text: 'Kafbat UI', href: '/blog/2026-12-kafka-ui-alternative-kafbat-ui-vs-rahdar' },
    { text: 'AKHQ', href: '/blog/2026-12-akhq-alternative-akhq-vs-rahdar' },
    { text: 'RabbitMQ Management', href: '/blog/2026-12-rabbitmq-management-ui-alternative' },
    { text: 'All side by side', href: '/guide/compare' },
  ],
};

export const no = {
  headline: 'What it will not do.',
  items: [
    ['Show 0', 'for a number it could not read.'],
    ['Offer what your cluster cannot do.', 'Supported features lists it, with the reason.'],
    ['Reset a consumer group', 'that still has members.'],
    ['Browse a classic or quorum queue on RabbitMQ.', 'Reading would take the messages from their consumers.'],
    ['Start, stop or host your brokers.', 'It connects to the ones you run.'],
    ['Ask you to recreate its database.', 'An upgrade changes it in place and keeps your data.'],
  ],
};

export const close = {
  headline: 'Install it for your own clusters.',
  lead: NAME + ' and its Postgres, from the published image. You register your brokers in the UI.',
  after: 'Open http://localhost:8080 and sign in as admin. The password is printed once.',
  kubernetes: { text: 'Kubernetes with Helm', href: '/guide/kubernetes' },
  size: 'At least 2 vCPU and 2 GB for ' + NAME + ', and the same for PostgreSQL.',
  star: 'Star on GitHub',
  quickstart: { text: 'Quickstart, step by step', href: '/guide/quickstart' },
  trust: { text: 'Verify the signed image', href: '/guide/verify-releases' },
};

export const footer = {
  links: [
    { text: 'Docs', href: '/guide/' },
    { text: 'Blog', href: '/blog/' },
    { text: 'GitHub', href: 'https://github.com/sudoitir/rahdar' },
    { text: 'Releases', href: 'https://github.com/sudoitir/rahdar/releases' },
    { text: 'Verify releases', href: '/guide/verify-releases' },
    { text: 'Licence (Apache-2.0)', href: 'https://github.com/sudoitir/rahdar/blob/main/LICENSE' },
    { text: 'Privacy', href: '/privacy' },
  ],
  marks: [
    'Apache Kafka, Apache ActiveMQ and Apache ActiveMQ Artemis are trademarks of the Apache Software Foundation. ' + NAME + ' is an independent project. It is not produced by, endorsed by, or affiliated with the Apache Software Foundation. References to “Kafka”, “ActiveMQ” and “Artemis” in this project describe the brokers that ' + NAME + ' manages, as nominative use under trademark law.',
    'RabbitMQ is a trademark of its owner. ' + NAME + ' is not affiliated with or endorsed by it. References to “RabbitMQ” in this project describe the broker that ' + NAME + ' manages, as nominative use under trademark law.',
  ],
  name: 'Rahdar is Persian for road-keeper.',
};
