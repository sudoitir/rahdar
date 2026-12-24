import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { http, HttpResponse } from 'msw';
import { Notifications, notifications } from '@mantine/notifications';
import { act, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { paged } from '../../../kernel/api/paging.ts';
import { holding } from '../../../test/access.ts';
import { renderWithProviders } from '../../../test/render.tsx';
import { server } from '../../../test/setup.ts';
import type { ConnectionCheck, LoadedSystem, RegisterClusterRequest } from '../api.ts';

const navigateSpy = vi.fn();
vi.mock('@tanstack/react-router', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  useNavigate: () => navigateSpy,
  // A plain anchor that stays on the page: the router is not under test, and the document cannot navigate.
  Link: ({ children, to, onClick, ...rest }: { children: React.ReactNode; to: string; onClick?: () => void }) => (
    <a
      href={to}
      {...rest}
      onClick={(event) => {
        event.preventDefault();
        onClick?.();
      }}
    >
      {children}
    </a>
  ),
}));

const { RegisterClusterForm } = await import('./RegisterClusterForm.tsx');

const SYSTEMS: Record<string, LoadedSystem> = {
  activemq: {
    id: 'activemq',
    name: 'Apache ActiveMQ Classic',
    supportedVersions: '5.17+',
    connection: 'jolokia-seeds',
  },
  artemis: { id: 'artemis', name: 'Apache ActiveMQ Artemis', supportedVersions: '2.30+', connection: 'jolokia-seeds' },
  kafka: { id: 'kafka', name: 'Apache Kafka', supportedVersions: '2.1+', connection: 'bootstrap' },
  rabbitmq: { id: 'rabbitmq', name: 'RabbitMQ', supportedVersions: '3.12+', connection: 'management-api' },
};

type Feature = ConnectionCheck['features'][number];
const feature = (over: Partial<Feature> & Pick<Feature, 'id' | 'label' | 'state'>): Feature => ({
  group: 'messages',
  access: 'READ',
  reason: '',
  nodes: [],
  ...over,
});

const FEATURES: Feature[] = [
  feature({ id: 'messages.browse', label: 'Browse messages', state: 'AVAILABLE' }),
  feature({
    id: 'messages.expire',
    label: 'Expire a message',
    access: 'WRITE',
    state: 'UNAVAILABLE',
    reason: 'Classic has no expiry by hand.',
  }),
  feature({
    id: 'messages.configure',
    label: 'Change a queue limit',
    access: 'WRITE',
    state: 'UNAVAILABLE',
    reason: 'The account may not change broker settings.',
    remedy: { kind: 'CREDENTIALS', text: 'Grant the account the operator role in jetty-realm.properties.' },
  }),
  feature({
    id: 'metrics.latency',
    label: 'Message latency',
    state: 'UNKNOWN',
    reason: 'Not measured until a message moves.',
  }),
  feature({ id: 'routing.other', label: 'Bind an exchange', state: 'NOT_APPLICABLE', reason: 'Not on this system.' }),
];

function node(id: string, over: Partial<ConnectionCheck['nodes'][number]> = {}): ConnectionCheck['nodes'][number] {
  return {
    id,
    address: `http://${id}:8161/api/jolokia`,
    functions: ['BROKER'],
    outcome: 'OK',
    cause: null,
    message: null,
    version: { text: '5.18.3', support: 'SUPPORTED' },
    ...over,
  };
}

function check(system: string, over: Partial<ConnectionCheck> = {}): ConnectionCheck {
  return {
    system,
    version: { text: '5.18.3', exact: true },
    supported: true,
    clusterId: null,
    alreadyRegistered: null,
    nodes: [node('a', { serving: 'ACTIVE' }), node('b', { serving: 'STANDBY' })],
    quorum: null,
    access: [],
    contributions: {},
    features: FEATURES,
    ...over,
  };
}

let bodies: { dryRun: boolean; body: RegisterClusterRequest }[];
/** Answers the dry run with `dryRun` and a registration with a new cluster, keeping what was sent. */
function answer(dryRun: ConnectionCheck | Response) {
  server.use(
    http.post('*/api/v1/clusters', async ({ request }) => {
      const dry = new URL(request.url).searchParams.get('dryRun') === 'true';
      bodies.push({ dryRun: dry, body: (await request.json()) as RegisterClusterRequest });
      if (!dry) return HttpResponse.json({ id: 'c9', name: 'events' }, { status: 201 });
      return dryRun instanceof Response ? dryRun : HttpResponse.json(dryRun);
    }),
  );
}

function problem(status: number, body: Record<string, unknown>) {
  return HttpResponse.json({ status, ...body }, { status, headers: { 'Content-Type': 'application/problem+json' } });
}

function signedInWith(...permissions: string[]) {
  server.use(
    holding(...permissions),
    http.get('*/api/v1/environments', () =>
      HttpResponse.json(paged([{ id: 'e1', name: 'Production', colour: null, sortOrder: 1 }])),
    ),
  );
}

beforeEach(() => {
  bodies = [];
  navigateSpy.mockClear();
  signedInWith('cluster:write', 'environment:read');
});
afterEach(() => act(() => notifications.clean()));

type User = ReturnType<typeof userEvent.setup>;

function renderForm(id: string) {
  return renderWithProviders(
    <>
      <Notifications />
      <RegisterClusterForm system={SYSTEMS[id]} />
    </>,
  );
}

const field = (name: string | RegExp) => screen.getByRole('textbox', { name });
const press = (user: User, name: string) => user.click(screen.getByRole('button', { name }));

/** Fills one Classic node, 1-based. */
async function fillNode(user: User, n: number, name: string, openwire: string, jolokia: string) {
  await user.type(field(`Node ${n} name`), name);
  await user.type(field(`Node ${n} OpenWire URL`), openwire);
  await user.type(field(`Node ${n} Jolokia URL`), jolokia);
}

async function fillPair(user: User) {
  await fillNode(user, 1, 'a', 'tcp://a:61616', 'http://a:8161/api/jolokia');
  await user.click(screen.getByRole('button', { name: 'Add a node' }));
  await fillNode(user, 2, 'b', 'tcp://b:61616', 'http://b:8161/api/jolokia');
}

describe('RegisterClusterForm', () => {
  it('is one form for every system: who the cluster is first, then the endpoints particular to the system', () => {
    for (const id of Object.keys(SYSTEMS)) {
      const { unmount } = renderForm(id);
      expect(screen.getByRole('textbox', { name: 'Name' })).toBeInTheDocument();
      expect(screen.getByRole('textbox', { name: 'Description' })).toBeInTheDocument();
      expect(screen.getByRole('combobox', { name: 'Environment' })).toBeInTheDocument();
      expect(screen.getByRole('button', { name: 'Check connection' })).toBeInTheDocument();
      expect(screen.getByRole('button', { name: 'Register cluster' })).toBeInTheDocument();
      unmount();
    }
  });

  describe('ActiveMQ Classic endpoints', () => {
    it('asks each node for a name, an OpenWire URL and a Jolokia URL, and says every node is asked who serves', () => {
      renderForm('activemq');
      const first = screen.getByRole('group', { name: 'Node 1' });
      expect(within(first).getByRole('textbox', { name: 'Node 1 name' })).toBeInTheDocument();
      expect(within(first).getByRole('textbox', { name: 'Node 1 OpenWire URL' })).toBeInTheDocument();
      expect(within(first).getByRole('textbox', { name: 'Node 1 Jolokia URL' })).toHaveAccessibleDescription(
        /Every node is asked which one serves/,
      );
      expect(screen.queryByRole('button', { name: 'Remove node 1' })).not.toBeInTheDocument();
    });

    it('adds and removes nodes, up to eight', async () => {
      const user = userEvent.setup();
      renderForm('activemq');
      await press(user, 'Add a node');
      await user.type(field('Node 2 name'), 'b');
      await press(user, 'Remove node 1');
      expect(screen.getByRole('textbox', { name: 'Node 1 name' })).toHaveValue('b');
      expect(screen.queryByRole('group', { name: 'Node 2' })).not.toBeInTheDocument();

      for (let i = 0; i < 7; i++) await press(user, 'Add a node');
      expect(screen.getAllByRole('group', { name: /^Node \d$/ })).toHaveLength(8);
      expect(screen.getByRole('button', { name: 'Add a node' })).toBeDisabled();
      expect(screen.getByText('A cluster holds at most 8 nodes.')).toBeInTheDocument();
    });

    it('refuses an address of the wrong kind on blur, beside its field, and sends nothing', async () => {
      const user = userEvent.setup();
      answer(check('activemq'));
      renderForm('activemq');
      await user.type(field('Node 1 OpenWire URL'), 'http://a:61616');
      await user.tab();
      expect(await screen.findByText(/Start with tcp:\/\/ or ssl:\/\/ and give a host/)).toBeInTheDocument();

      await press(user, 'Check connection');
      expect(await screen.findByText('Name the node.')).toBeInTheDocument();
      expect(screen.getByText(/^Enter the Jolokia URL/)).toBeInTheDocument();
      expect(field('Node 1 name')).toHaveFocus();
      expect(bodies).toHaveLength(0);
    });

    it('offers the certificate only for an encrypted address, and warns about an account in the clear', async () => {
      const user = userEvent.setup();
      renderForm('activemq');
      expect(screen.queryByLabelText('Certificate', { selector: 'input' })).not.toBeInTheDocument();
      await user.type(field('User name'), 'admin');
      await user.type(field('Node 1 OpenWire URL'), 'tcp://a:61616');
      expect(await screen.findByText('The credentials travel unencrypted')).toBeInTheDocument();
      await user.clear(field('Node 1 OpenWire URL'));
      await user.type(field('Node 1 OpenWire URL'), 'ssl://a:61617');
      expect(screen.getByLabelText('Certificate', { selector: 'input' })).toBeInTheDocument();
    });

    it('puts the missing member of the account pair on its field', async () => {
      const user = userEvent.setup();
      renderForm('activemq');
      await user.type(field('User name'), 'admin');
      await user.tab();
      await user.tab();
      expect(
        await screen.findByText('Enter the password for this user name, or clear the user name.'),
      ).toBeInTheDocument();
    });

    it('checks and registers a pair as one connection, and opens the cluster', async () => {
      const user = userEvent.setup();
      answer(check('activemq'));
      renderForm('activemq');
      await user.type(screen.getByRole('textbox', { name: 'Name' }), 'events');
      await fillPair(user);
      await user.type(field('User name'), 'admin');
      await user.type(screen.getByLabelText('Password'), 'secret');
      await press(user, 'Check connection');
      await screen.findByText('What this cluster will offer');
      await press(user, 'Register cluster');

      expect(await screen.findByText('Registered cluster events')).toBeInTheDocument();
      expect(navigateSpy).toHaveBeenCalledWith({ to: '/clusters/c9' });
      const expected = {
        system: 'activemq',
        name: 'events',
        connection: {
          system: 'activemq',
          nodes: [
            { name: 'a', openwireUrl: 'tcp://a:61616', jolokiaUrl: 'http://a:8161/api/jolokia' },
            { name: 'b', openwireUrl: 'tcp://b:61616', jolokiaUrl: 'http://b:8161/api/jolokia' },
          ],
          credentials: { username: 'admin', password: 'secret' },
        },
      };
      expect(bodies.map((b) => b.dryRun)).toEqual([true, false]);
      expect(bodies[0].body).toMatchObject(expected);
      expect(bodies[1].body).toMatchObject(expected);
    });

    it('sends the watch interval that was set behind the disclosure, and none when it was not', async () => {
      const user = userEvent.setup();
      answer(check('activemq'));
      renderForm('activemq');
      await fillNode(user, 1, 'a', 'tcp://a:61616', 'http://a:8161/api/jolokia');
      await press(user, 'Check connection');
      await waitFor(() => expect(bodies).toHaveLength(1));
      expect(bodies[0].body.connection).not.toHaveProperty('watchIntervalSeconds');

      await press(user, 'Advanced: watch interval');
      await user.type(screen.getByLabelText(/Watch interval/), '30');
      await press(user, 'Check connection');
      await waitFor(() => expect(bodies).toHaveLength(2));
      expect(bodies[1].body.connection).toMatchObject({ watchIntervalSeconds: 30 });
    });
  });

  describe('the check and its preview', () => {
    it('lists each node with whether it serves, and what the cluster will, will not and may offer', async () => {
      const user = userEvent.setup();
      answer(check('activemq'));
      renderForm('activemq');
      await fillNode(user, 1, 'a', 'tcp://a:61616', 'http://a:8161/api/jolokia');
      await press(user, 'Check connection');

      const nodes = await screen.findByRole('table', { name: 'Nodes found by the check' });
      expect(within(nodes).getByText(/Serving/)).toBeInTheDocument();
      expect(within(nodes).getByText(/Standby/)).toBeInTheDocument();

      const lights = screen.getByRole('region', { name: 'Will light up' });
      expect(within(lights).getByText('Browse messages')).toBeInTheDocument();
      const missing = screen.getByRole('region', { name: 'Not on this cluster' });
      expect(within(missing).getByText('Expire a message')).toBeInTheDocument();
      expect(within(missing).getByText('Classic has no expiry by hand.')).toBeInTheDocument();
      expect(
        within(missing).getByText('Grant the account the operator role in jetty-realm.properties.'),
      ).toBeInTheDocument();
      expect(within(missing).getByText('The broker has no setting that turns this on.')).toBeInTheDocument();
      const unknown = screen.getByRole('region', { name: 'Not known yet' });
      expect(within(unknown).getByText('Message latency')).toBeInTheDocument();
      expect(screen.queryByText('Bind an exchange')).not.toBeInTheDocument();
      // A preview stores nothing: only the dry run went out.
      expect(bodies.map((b) => b.dryRun)).toEqual([true]);
    });

    it('refuses two serving nodes, with the reason, and keeps Register disabled', async () => {
      const user = userEvent.setup();
      answer(
        check('activemq', {
          nodes: [node('a', { serving: 'ACTIVE' }), node('b', { serving: 'ACTIVE' })],
          failure: {
            cause: 'two-serving',
            message: 'a and b both serve the same store.',
            next: 'Stop one of them.',
          },
        }),
      );
      renderForm('activemq');
      await fillPair(user);
      await press(user, 'Check connection');

      expect(await screen.findByText('Two nodes both serve this store')).toBeInTheDocument();
      expect(screen.getByText('Next: Stop one of them.')).toBeInTheDocument();
      expect(screen.getByRole('button', { name: 'Register cluster' })).toBeDisabled();
      expect(
        screen.getByText('Two nodes both serve this store. Stop one of them, then check again.'),
      ).toBeInTheDocument();
    });

    it('refuses two serving nodes even when the check carries no failure', async () => {
      const user = userEvent.setup();
      answer(check('activemq', { nodes: [node('a', { serving: 'ACTIVE' }), node('b', { serving: 'ACTIVE' })] }));
      renderForm('activemq');
      await fillPair(user);
      await press(user, 'Check connection');

      expect(await screen.findByText('Two nodes both serve this store')).toBeInTheDocument();
      expect(screen.getByRole('button', { name: 'Register cluster' })).toBeDisabled();
    });

    it('shows an address the endpoint policy refused on the field the server named', async () => {
      const user = userEvent.setup();
      answer(
        problem(422, {
          type: 'https://rahdar.dev/problems/endpoint-refused',
          title: 'This address is not allowed',
          detail: 'The host resolves to a link-local address, so Rahdar will not connect to it.',
          field: 'nodes[1].jolokiaUrl',
          rule: 'link-local',
        }),
      );
      renderForm('activemq');
      await fillPair(user);
      await press(user, 'Check connection');

      const refused = field('Node 2 Jolokia URL');
      await waitFor(() => expect(refused).toBeInvalid());
      expect(refused).toHaveAccessibleDescription(/The host resolves to a link-local address/);
      expect(field('Node 1 Jolokia URL')).toBeValid();
      // Said once, on its field, and not again as an error under the form.
      expect(screen.getAllByText(/The host resolves to a link-local address/)).toHaveLength(1);
      expect(screen.getByRole('button', { name: 'Register cluster' })).toBeDisabled();
    });

    it('keeps Register disabled, with its reason, until a check passed on these exact inputs', async () => {
      const user = userEvent.setup();
      answer(check('kafka', { version: { text: 'at least 3.5', exact: false }, nodes: [node('1')] }));
      renderForm('kafka');
      expect(screen.getByRole('button', { name: 'Register cluster' })).toBeDisabled();
      expect(
        screen.getByText('Fill in the empty or invalid fields above, then check the connection.'),
      ).toBeInTheDocument();

      await user.type(field(/Bootstrap servers/), 'k1:9092');
      expect(screen.getByText('Check the connection first.')).toBeInTheDocument();
      await press(user, 'Check connection');
      await screen.findByText('Apache Kafka at least 3.5');
      expect(screen.getByRole('button', { name: 'Register cluster' })).toBeEnabled();

      await user.type(field(/Bootstrap servers/), ' k9');
      expect(screen.getByRole('button', { name: 'Register cluster' })).toBeDisabled();
      expect(
        screen.getByText('Check the connection again: the details changed since the last check.'),
      ).toBeInTheDocument();
    });

    it('names the cause of a failed check and its next step, and keeps Register disabled', async () => {
      const user = userEvent.setup();
      answer(
        check('kafka', {
          nodes: [],
          failure: { cause: 'DNS', message: 'It went wrong here.', next: 'Do this next.' },
        }),
      );
      renderForm('kafka');
      await user.type(field(/Bootstrap servers/), 'k1:9092');
      await press(user, 'Check connection');

      expect(await screen.findByText('The name does not resolve')).toBeInTheDocument();
      expect(screen.getByText('Next: Do this next.')).toBeInTheDocument();
      expect(screen.getByRole('button', { name: 'Register cluster' })).toBeDisabled();
      expect(
        screen.getByText('The check did not pass. Fix what it reports above, then check again.'),
      ).toBeInTheDocument();
    });

    it('says which cluster already has the brokers, links to it and will not register them again', async () => {
      const user = userEvent.setup();
      answer(
        problem(409, {
          type: 'https://rahdar.dev/problems/cluster-already-registered',
          title: 'These brokers are already registered',
          detail: 'These brokers are already registered as the cluster "prod-emea".',
          existingClusterId: 'c1',
          existingClusterName: 'prod-emea',
        }),
      );
      renderForm('artemis');
      await user.type(screen.getByLabelText(/Broker management URL/), 'broker-1');
      await press(user, 'Check connection');

      expect(await screen.findByRole('link', { name: 'Open prod-emea' })).toHaveAttribute('href', '/clusters/c1');
      expect(screen.getByRole('button', { name: 'Register cluster' })).toBeDisabled();
      expect(
        screen.getByText('These brokers are registered already, so there is nothing to register.'),
      ).toBeInTheDocument();
    });
  });

  describe('permission', () => {
    it('keeps Register visible and disabled for someone without cluster:write, and says why', async () => {
      const user = userEvent.setup();
      signedInWith('environment:read');
      renderForm('activemq');

      const register = screen.getByRole('button', { name: 'Register cluster' });
      await waitFor(() => expect(register).toBeDisabled());
      await user.click(await screen.findByRole('button', { name: 'Why registering a cluster is unavailable' }));
      expect(
        await screen.findByText('Registering a cluster needs the cluster:write permission on Rahdar.'),
      ).toBeInTheDocument();
    });

    it('offers Register while the grants are still loading', () => {
      renderForm('activemq');
      expect(screen.getByRole('button', { name: 'Register cluster' })).toBeInTheDocument();
      expect(
        screen.queryByRole('button', { name: 'Why registering a cluster is unavailable' }),
      ).not.toBeInTheDocument();
    });
  });

  describe('Kafka endpoints', () => {
    it('shows each server typed as its own entry, and registers the connection', async () => {
      const user = userEvent.setup();
      answer(check('kafka', { version: { text: 'at least 3.5', exact: false }, nodes: [node('1')] }));
      renderForm('kafka');
      await user.type(field(/Bootstrap servers/), 'k1:9092, k2{enter}k3:9093');
      const entries = screen.getByRole('group', { name: 'Servers entered' });
      expect(
        within(entries)
          .getAllByText(/^k\d:\d+$/)
          .map((e) => e.textContent),
      ).toEqual(['k1:9092', 'k2:9092', 'k3:9093']);

      await user.type(screen.getByRole('textbox', { name: 'Name' }), 'events');
      await press(user, 'Check connection');
      await screen.findByText('Apache Kafka at least 3.5');
      await press(user, 'Register cluster');
      expect(await screen.findByText('Registered cluster events')).toBeInTheDocument();
      expect(bodies.at(-1)?.body).toMatchObject({
        system: 'kafka',
        name: 'events',
        connection: {
          system: 'kafka',
          bootstrapServers: ['k1:9092', 'k2:9092', 'k3:9093'],
          securityProtocol: 'PLAINTEXT',
        },
      });
    });

    it('refuses a server written with a scheme, beside its field, and sends nothing', async () => {
      const user = userEvent.setup();
      answer(check('kafka'));
      renderForm('kafka');
      await user.type(field(/Bootstrap servers/), 'PLAINTEXT://k1:9092');
      await press(user, 'Check connection');
      expect(await screen.findByText(/Remove the scheme/)).toBeInTheDocument();
      expect(bodies).toHaveLength(0);
    });
  });

  describe('RabbitMQ endpoints', () => {
    it('registers management URLs, AMQP endpoints and an account as one connection', async () => {
      const user = userEvent.setup();
      answer(check('rabbitmq', { version: { text: '3.13.1', exact: true }, nodes: [node('rabbit@r1')] }));
      renderForm('rabbitmq');
      await user.type(screen.getByLabelText('Management URLs'), 'http://r1:15672');
      await user.type(screen.getByLabelText('AMQP endpoints'), 'amqp://r1:5672');
      await user.type(field('User name'), 'guest');
      await user.type(screen.getByLabelText('Password'), 'guest');
      await press(user, 'Check connection');
      await screen.findByText('RabbitMQ 3.13.1');
      await press(user, 'Register cluster');

      await waitFor(() => expect(bodies).toHaveLength(2));
      expect(bodies[1].body).toMatchObject({
        system: 'rabbitmq',
        connection: {
          system: 'rabbitmq',
          managementUrls: ['http://r1:15672'],
          amqpEndpoints: ['amqp://r1:5672'],
          credentials: { username: 'guest', password: 'guest' },
        },
      });
    });

    it('asks for a token instead of the account when the credential is a token', async () => {
      const user = userEvent.setup();
      renderForm('rabbitmq');
      await user.click(screen.getByRole('combobox', { name: 'Credentials' }));
      await user.click(await screen.findByRole('option', { name: /token/i }));
      expect(screen.getByLabelText('Token')).toBeInTheDocument();
      expect(screen.queryByRole('textbox', { name: 'User name' })).not.toBeInTheDocument();
    });
  });

  describe('Artemis endpoints', () => {
    const artemis = (over: Partial<ConnectionCheck> = {}) =>
      check('artemis', {
        version: { text: '2.40.0', exact: true },
        nodes: [node('broker-1')],
        adoption: {
          counts: { addresses: 3, addressSettings: 2, securitySettings: 1, diverts: 0 },
          disagreements: [],
          notes: [],
        },
        ...over,
      });

    it('prefills the management URL pattern from the first seed and sends it with the accounts', async () => {
      const user = userEvent.setup();
      answer(artemis());
      renderForm('artemis');
      await user.type(screen.getByLabelText(/Broker management URL/), 'broker-1');
      await user.type(field('Username'), 'admin');
      await user.type(screen.getByLabelText('Password'), 'secret');
      await press(user, 'Check connection');
      await screen.findByText('Apache ActiveMQ Artemis 2.40.0');

      expect(bodies[0].body).toMatchObject({
        system: 'artemis',
        connection: {
          system: 'artemis',
          seedUrls: ['http://broker-1:8161/console/jolokia'],
          credentials: { username: 'admin', password: 'secret' },
          managementUrlPattern: 'http://{host}:8161/console/jolokia',
        },
      });
    });

    it('offers to adopt the running configuration, on when the nodes agree, and sends the choice', async () => {
      const user = userEvent.setup();
      answer(artemis());
      renderForm('artemis');
      await user.type(screen.getByLabelText(/Broker management URL/), 'broker-1');
      await press(user, 'Check connection');

      const adopt = await screen.findByRole('switch', { name: /Adopt what the brokers run/ });
      expect(adopt).toBeChecked();
      expect(adopt).toHaveAccessibleDescription(/3 addresses, 2 address settings, 1 security setting, 0 diverts/);
      await press(user, 'Register cluster');
      await waitFor(() => expect(bodies).toHaveLength(2));
      expect(bodies[0].body.adopt).toBe(false);
      expect(bodies[1].body.adopt).toBe(true);
    });

    it('leaves the adoption off and lists the disagreements when the nodes disagree', async () => {
      const user = userEvent.setup();
      answer(
        artemis({
          adoption: {
            counts: { addresses: 3, addressSettings: 2, securitySettings: 1, diverts: 0 },
            disagreements: ["Address settings for orders differ between a and b; a's were kept."],
            notes: [],
          },
        }),
      );
      renderForm('artemis');
      await user.type(screen.getByLabelText(/Broker management URL/), 'broker-1');
      await press(user, 'Check connection');

      expect(await screen.findByRole('switch', { name: /Adopt what the brokers run/ })).not.toBeChecked();
      expect(screen.getByText(/Address settings for orders differ between a and b/)).toBeInTheDocument();
    });

    it('refuses an account typed into a management URL and says where it goes', async () => {
      const user = userEvent.setup();
      answer(artemis());
      renderForm('artemis');
      await user.type(screen.getByLabelText(/Broker management URL/), 'http://admin:secret@broker-1:8161');
      await press(user, 'Check connection');

      expect(await screen.findByText(/Put the account in the Management account fields/)).toBeInTheDocument();
      expect(bodies).toHaveLength(0);
    });

    it('warns before registering a broker newer than Rahdar has tested, and still lets it register', async () => {
      const user = userEvent.setup();
      answer(artemis({ nodes: [node('broker-1', { version: { text: '2.60.0', support: 'NEWER_THAN_TESTED' } })] }));
      renderForm('artemis');
      await user.type(screen.getByLabelText(/Broker management URL/), 'broker-1');
      await press(user, 'Check connection');

      expect(await screen.findByText('Newer Apache ActiveMQ Artemis than Rahdar has tested')).toBeInTheDocument();
      expect(screen.getByText(/broker-1 runs Apache ActiveMQ Artemis 2\.60\.0/)).toBeInTheDocument();
      expect(screen.getByRole('button', { name: 'Register cluster' })).toBeEnabled();
    });

    it('lists an operation the brokers are too old for, and what a capability gap needs in broker.xml', async () => {
      const user = userEvent.setup();
      answer(
        artemis({
          access: [
            {
              capability: 'version-gate:Doing X',
              applicable: true,
              status: 'UNAVAILABLE',
              reason: 'Doing X needs Artemis 2.60.0 or later. This cluster runs broker-1 (2.40.0).',
            },
            {
              capability: 'notifications',
              applicable: true,
              status: 'UNAVAILABLE',
              reason: 'The broker has no notification address.',
              snippet: '<address name="notif"/>',
            },
          ],
        }),
      );
      renderForm('artemis');
      await user.type(screen.getByLabelText(/Broker management URL/), 'broker-1');
      await press(user, 'Check connection');

      expect(await screen.findByText(/Doing X needs Artemis 2\.60\.0 or later/)).toBeInTheDocument();
      expect(screen.getByText('<address name="notif"/>')).toBeInTheDocument();
      // A gap in what the account may do opens the advanced fields on its own.
      expect(screen.getByRole('button', { name: /Advanced/ })).toHaveAttribute('aria-expanded', 'true');
    });

    it('states why a broker older than the supported minimum is refused', async () => {
      const user = userEvent.setup();
      answer(
        artemis({
          supported: false,
          failure: {
            cause: 'UNSUPPORTED_VERSION',
            message: 'The broker runs Artemis 2.31.2. Rahdar supports Artemis 2.33.0 and later.',
            next: 'Upgrade the broker to register it.',
          },
        }),
      );
      renderForm('artemis');
      await user.type(screen.getByLabelText(/Broker management URL/), 'broker-1');
      await press(user, 'Check connection');

      expect(await screen.findByText(/Rahdar supports Artemis 2\.33\.0 and later/)).toBeInTheDocument();
      expect(screen.getByText('Next: Upgrade the broker to register it.')).toBeInTheDocument();
      expect(screen.getByRole('button', { name: 'Register cluster' })).toBeDisabled();
      // Nothing was edited, so the hint must not claim the details changed.
      expect(
        screen.getByText('The check did not pass. Fix what it reports above, then check again.'),
      ).toBeInTheDocument();
    });

    it('lists each node with what the management and the Core account each did there', async () => {
      const user = userEvent.setup();
      const detail = { nativeNodeId: 'node-a', urlProblem: null, haRole: 'PRIMARY' };
      answer(
        artemis({
          nodes: [
            node('broker-1', {
              artemis: { ...detail, urlSource: 'SEED', management: 'ACCEPTED', core: 'REJECTED' },
            }),
            node('broker-2', {
              address: null,
              artemis: {
                ...detail,
                haRole: 'BACKUP',
                urlSource: null,
                urlProblem: 'OTHER_BROKER',
                management: 'ACCEPTED',
                core: 'NOT_TRIED',
              },
            }),
          ],
        }),
      );
      renderForm('artemis');
      await user.type(screen.getByLabelText(/Broker management URL/), 'broker-1');
      await press(user, 'Check connection');

      const table = await screen.findByRole('table', { name: 'Nodes found by the check' });
      const primary = within(table).getByRole('row', { name: /broker-1/ });
      expect(primary).toHaveTextContent('Accepted');
      expect(primary).toHaveTextContent('Rejected');
      expect(primary).toHaveTextContent('From the registered seed address');
      const backup = within(table).getByRole('row', { name: /broker-2/ });
      expect(backup).toHaveTextContent(
        'No management URL: a different broker answered at the address the pattern gives',
      );
      expect(backup).toHaveTextContent('Not tried');
    });

    it('asks for a new check once the URLs are edited after a check', async () => {
      const user = userEvent.setup();
      answer(artemis());
      renderForm('artemis');
      await user.type(screen.getByLabelText(/Broker management URL/), 'broker-1');
      await press(user, 'Check connection');
      await screen.findByRole('table', { name: 'Nodes found by the check' });

      await press(user, 'Add another seed');
      await user.type(screen.getByLabelText(/Another management URL/), 'broker-2');
      expect(await screen.findByText(/details changed since the last check/)).toBeInTheDocument();
      expect(screen.getByRole('button', { name: 'Register cluster' })).toBeDisabled();
    });

    it('adds and removes another seed', async () => {
      const user = userEvent.setup();
      renderForm('artemis');
      await press(user, 'Add another seed');
      expect(screen.getByLabelText('Another management URL (2)')).toBeInTheDocument();
      await press(user, 'Remove management URL 2');
      expect(screen.queryByLabelText('Another management URL (2)')).not.toBeInTheDocument();
    });

    it('shows an address the endpoint policy refused on the seed it names', async () => {
      const user = userEvent.setup();
      answer(
        problem(422, {
          type: 'https://rahdar.dev/problems/endpoint-refused',
          title: 'This address is not allowed',
          detail: 'The host resolves to a link-local address.',
          field: 'seedUrls[0]',
          rule: 'link-local',
        }),
      );
      renderForm('artemis');
      await user.type(screen.getByLabelText(/Broker management URL/), '169.254.169.254');
      await press(user, 'Check connection');

      await waitFor(() => expect(screen.getByLabelText(/Broker management URL/)).toBeInvalid());
      expect(screen.getAllByText('The host resolves to a link-local address.')).toHaveLength(1);
    });
  });
});
