import { useState } from 'react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { describe, expect, it } from 'vitest';
import { userEvent } from 'vitest/browser';
import { useForm } from '@mantine/form';
import { screen } from '@testing-library/react';

import { axeViolations, contentWidth, Frame, renderThemed, SCHEMES, settle } from '../../test/browser.tsx';
import type { ConnectionCheck } from './api.ts';
import { KAFKA_EMPTY, kafkaProblems, type KafkaFields } from './kafkaConnection.ts';
import { ConnectionCheckPanel } from './ConnectionCheckPanel.tsx';
import { KafkaConnectionFields } from './KafkaConnectionFields.tsx';

/** The Kafka registration parts as Chromium lays them out and a keyboard walks them. */

const LONG = 'broker-with-a-very-long-advertised-host-name.eu-west-1.internal.example.com';

function check(over: Partial<ConnectionCheck> = {}): ConnectionCheck {
  return {
    system: 'kafka',
    version: { text: 'at least 3.5', mode: 'ZooKeeper', exact: false },
    supported: true,
    clusterId: 'Mk3OEYBSD34fcwNTJENDM2Qk',
    alreadyRegistered: null,
    nodes: [
      { id: '1', address: `${LONG}:9092`, functions: ['BROKER'], outcome: 'OK', cause: null, message: null },
      {
        id: '2',
        address: `internal-${LONG}:9092`,
        functions: ['BROKER', 'CONTROLLER'],
        outcome: 'UNREACHABLE',
        cause: 'DNS',
        message: 'unknown host',
      },
    ],
    quorum: { available: false, reason: 'the cluster runs ZooKeeper' },
    access: [
      {
        capability: 'Read consumer group offsets',
        applicable: true,
        status: 'UNAVAILABLE',
        reason: 'The account may not describe groups',
        cause: 'account',
      },
    ],
    failure: null,
    contributions: {},
    features: [],
    ...over,
  };
}

const ACCESS: ConnectionCheck['access'] = [
  {
    capability: 'kafka.alter-cluster',
    applicable: true,
    status: 'UNAVAILABLE',
    reason: 'The account may not reassign partitions, elect leaders or change access rules.',
    cause: 'account',
    remedy: {
      text: 'Grant Alter on the cluster.',
      snippet:
        'kafka-acls.sh --bootstrap-server <host:port> --add --allow-principal User:<account> --operation Alter --cluster\n',
      mediaType: 'text/x-shellscript',
    },
  },
  {
    capability: 'kafka.fenced-brokers',
    applicable: true,
    status: 'UNAVAILABLE',
    reason: 'Listing fenced brokers needs Kafka 4.0 or later.',
    cause: 'version',
  },
  {
    capability: 'messages.browse',
    applicable: true,
    status: 'UNKNOWN',
    reason: 'Not tried: the first real call settles it.',
  },
  {
    capability: 'messages.send',
    applicable: true,
    status: 'UNKNOWN',
    reason: 'Not tried: the first real call settles it.',
  },
];

const CAUSES = ['DNS', 'REFUSED', 'TIMEOUT', 'TLS', 'AUTHENTICATION', 'AUTHORIZATION', 'UNSUPPORTED_VERSION'] as const;

describe.each(SCHEMES)('the Kafka connection check in the %s scheme', (scheme) => {
  it.each([contentWidth(1280), 640])('is axe-clean and inside its box at %i px, partly reached', async (width) => {
    const { container } = renderThemed(
      <Frame width={width} height={900}>
        <ConnectionCheckPanel check={check()} />
      </Frame>,
      scheme,
    );
    const panel = await screen.findByText('Some nodes were not reached');
    await settle(() => String(container.scrollWidth));
    const frame = panel.closest('[aria-live]')!.parentElement!;
    expect(frame.scrollWidth).toBeLessThanOrEqual(frame.clientWidth);
    expect(await axeViolations(container)).toEqual([]);
  });

  it.each(CAUSES)('is axe-clean for the failure cause %s', async (cause) => {
    const { container } = renderThemed(
      <Frame width={contentWidth(1280)} height={900}>
        <ConnectionCheckPanel
          check={check({ failure: { cause, message: 'It failed here.', next: 'Do this.' }, nodes: [] })}
        />
      </Frame>,
      scheme,
    );
    await screen.findByText('Next: Do this.');
    expect(await axeViolations(container)).toEqual([]);
  });
});

describe.each(SCHEMES)('the services beside the brokers in the %s scheme', (scheme) => {
  it('says which service cannot be used, why, and that the cluster can still be registered', async () => {
    const { container } = renderThemed(
      <Frame width={640} height={900}>
        <ConnectionCheckPanel
          check={check({
            endpoints: [
              { plane: 'SCHEMA_REGISTRY', address: `https://${LONG}:8081`, outcome: 'OK', cause: null, message: null },
              {
                plane: 'CONNECT',
                address: `https://${LONG}:8083`,
                outcome: 'UNUSABLE',
                cause: null,
                message: 'The Connect cluster refused the credentials.',
              },
            ],
            access: [
              {
                capability: 'kafka.connect',
                applicable: true,
                status: 'UNAVAILABLE',
                reason: 'The Connect cluster refused the credentials.',
              },
            ],
          })}
        />
      </Frame>,
      scheme,
    );
    expect(await screen.findByText('Kafka Connect cannot be used')).toBeInTheDocument();
    expect(screen.getByText(/Its connectors stay unavailable until this is fixed/)).toBeInTheDocument();
    expect(screen.queryByText('Schema Registry cannot be used')).not.toBeInTheDocument();
    expect(screen.queryByText('Some endpoints were not reached')).not.toBeInTheDocument();
    expect(screen.queryByText('What this account cannot do')).not.toBeInTheDocument();
    expect(screen.getByText('Not usable')).toBeInTheDocument();
    expect(screen.getAllByText('The Connect cluster refused the credentials.')).toHaveLength(1);
    await settle(() => String(container.scrollWidth));
    const frame = container.querySelector('[aria-live]')!.parentElement!;
    expect(frame.scrollWidth).toBeLessThanOrEqual(frame.clientWidth);
    expect(await axeViolations(container)).toEqual([]);
  });
});

describe.each(SCHEMES)('what the account may do in the %s scheme', (scheme) => {
  it('leads with the rights it lacks and what grants them, and says the rest once', async () => {
    const { container } = renderThemed(
      <Frame width={640} height={900}>
        <ConnectionCheckPanel check={check({ access: ACCESS })} />
      </Frame>,
      scheme,
    );
    expect(await screen.findByText('What this account cannot do')).toBeInTheDocument();
    expect(screen.getByRole('textbox', { name: 'How to get it: Alter cluster' })).toHaveTextContent(
      '--operation Alter --cluster',
    );
    expect(screen.getByText('Fenced brokers')).toBeInTheDocument();
    expect(screen.getByText('Browse messages, Send messages')).toBeInTheDocument();
    expect(screen.queryByText(/kafka\.alter-cluster/)).not.toBeInTheDocument();
    await settle(() => String(container.scrollWidth));
    const frame = container.querySelector('[aria-live]')!.parentElement!;
    expect(frame.scrollWidth).toBeLessThanOrEqual(frame.clientWidth);
    expect(await axeViolations(container)).toEqual([]);
  });
});

/** Opens the focused list and walks it with the arrow keys to the option, as a keyboard user would. */
async function chooseByKeyboard(option: string) {
  await userEvent.keyboard('{ArrowDown}');
  for (let step = 0; step < 6; step++) {
    const active = document.querySelector('[role="option"][data-combobox-selected]');
    if (active?.textContent === option) break;
    await userEvent.keyboard('{ArrowDown}');
  }
  await userEvent.keyboard('{Enter}');
}

function Fields() {
  const form = useForm<KafkaFields>({
    initialValues: KAFKA_EMPTY,
    validateInputOnBlur: true,
    validate: (values) => kafkaProblems(values),
  });
  const [queryClient] = useState(() => new QueryClient({ defaultOptions: { queries: { retry: false } } }));
  return (
    <QueryClientProvider client={queryClient}>
      <form noValidate>
        <KafkaConnectionFields form={form} />
      </form>
    </QueryClientProvider>
  );
}

describe('the Kafka connection fields by keyboard', () => {
  it('walks from the servers to the credentials of a SASL protocol without a pointer', async () => {
    renderThemed(
      <Frame width={contentWidth(1280)} height={900}>
        <Fields />
      </Frame>,
      'light',
    );
    const servers = await screen.findByRole('textbox', { name: /Bootstrap servers/ });
    servers.focus();
    await userEvent.keyboard('k1, k2');
    await userEvent.tab();
    expect(screen.getByRole('combobox', { name: 'Security protocol' })).toHaveFocus();

    // Open the list, move to "SASL over TLS" and choose it.
    await chooseByKeyboard('SASL over TLS');
    expect(await screen.findByRole('combobox', { name: 'SASL mechanism' })).toBeInTheDocument();
    expect(screen.getByText(/Host name verification is always on/)).toBeInTheDocument();

    await userEvent.tab();
    expect(screen.getByRole('combobox', { name: 'SASL mechanism' })).toHaveFocus();
    await chooseByKeyboard('PLAIN');
    await userEvent.tab();
    expect(screen.getByLabelText('Username')).toHaveFocus();
    await userEvent.tab();
    expect(screen.getByLabelText('Password')).toHaveFocus();
  });

  it('asks an OAuth client for where it signs in, and a token only when that is chosen', async () => {
    const { container } = renderThemed(
      <Frame width={contentWidth(1280)} height={1000}>
        <Fields />
      </Frame>,
      'light',
    );
    (await screen.findByRole('combobox', { name: 'Security protocol' })).focus();
    await chooseByKeyboard('SASL over TLS');
    (await screen.findByRole('combobox', { name: 'SASL mechanism' })).focus();
    await chooseByKeyboard('OAUTHBEARER');
    await userEvent.tab();
    expect(screen.getByRole('combobox', { name: 'Sign in with' })).toHaveFocus();
    await userEvent.tab();
    expect(screen.getByRole('textbox', { name: 'Token endpoint' })).toHaveFocus();
    await userEvent.keyboard('login.example');
    await userEvent.tab();
    expect(await screen.findByText('Enter the token endpoint, as an http or https URL.')).toBeInTheDocument();
    expect(screen.getByLabelText('Client secret')).toBeInTheDocument();
    expect(await axeViolations(container)).toEqual([]);

    screen.getByRole('combobox', { name: 'Sign in with' }).focus();
    await chooseByKeyboard('A token');
    expect(await screen.findByLabelText('Token')).toBeInTheDocument();
    expect(screen.getByText('The connection stops when the token expires.')).toBeInTheDocument();
    expect(screen.queryByLabelText('Client secret')).not.toBeInTheDocument();
  });

  it('is axe-clean with the SASL fields open', async () => {
    const { container } = renderThemed(
      <Frame width={contentWidth(1280)} height={900}>
        <Fields />
      </Frame>,
      'dark',
    );
    const protocol = await screen.findByRole('combobox', { name: 'Security protocol' });
    protocol.focus();
    await chooseByKeyboard('SASL over plaintext');
    await screen.findByText('The credentials travel unencrypted');
    expect(await axeViolations(container)).toEqual([]);
  });
});
