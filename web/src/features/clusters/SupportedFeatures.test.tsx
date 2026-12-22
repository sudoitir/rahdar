import { describe, expect, it } from 'vitest';
import { http, HttpResponse } from 'msw';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { ledger } from '../../test/features.ts';
import { renderAppAt } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';
import { manifestHandler } from '../../test/manifest.ts';
import { KAFKA_KINDS, KAFKA_SYSTEM } from '../../test/wire.ts';

const CLUSTER = 'k1';

const open = (search = '') => renderAppAt(`/clusters/k1/settings?tab=supported-features${search}`);

type Over = Parameters<typeof ledger>[1];

function serve(states: Parameters<typeof ledger>[0], over: Over = {}, permissions = ['*']) {
  server.use(
    manifestHandler([]),
    http.get('*/api/v1/auth/me', () =>
      HttpResponse.json({
        id: 'u1',
        username: 'operator',
        mustChangePassword: false,
        grants: [{ scopeType: 'GLOBAL', scopeId: null, permissions }],
      }),
    ),
    http.get('*/api/v1/clusters/:id', () =>
      HttpResponse.json({
        id: CLUSTER,
        name: 'events',
        system: KAFKA_SYSTEM,
        kinds: KAFKA_KINDS,
        topology: { clusterId: CLUSTER, nodes: [] },
        features: ledger(states, over),
        health: {
          clusterId: CLUSTER,
          level: 'OK',
          liveEndpointNames: [],
          splitBrain: 'NONE',
          replicationBehind: false,
          notes: [],
        },
      }),
    ),
  );
}

const SCHEMAS = {
  'kafka.schemas': {
    label: 'Schemas',
    group: 'configuration',
    state: 'UNAVAILABLE',
    reason: 'No schema registry is configured.',
    remedy: {
      kind: 'CONFIGURATION',
      text: 'Give Rahdar the registry address.',
      snippet: 'schema.registry.url=http://registry:8081',
      mediaType: 'text/plain',
    },
  },
  'kafka.groups': { label: 'Consumer groups', group: 'messaging', state: 'AVAILABLE' },
  'kafka.transactions': { label: 'Transactions', group: 'activity', state: 'UNKNOWN' },
} as const;

describe('SupportedFeatures', () => {
  it('lists every feature under the sidebar group it belongs to, with its state in words', async () => {
    serve(SCHEMAS);
    open();

    expect(await screen.findByRole('button', { name: /Schemas/ })).toHaveTextContent('Not available');
    expect(screen.getByRole('button', { name: /Consumer groups/ })).toHaveTextContent('Available');
    expect(screen.getByRole('button', { name: /Transactions/ })).toHaveTextContent('Unknown');
    expect(screen.getByRole('region', { name: 'Configuration' })).toContainElement(
      screen.getByRole('button', { name: /Schemas/ }),
    );
  });

  it('opens a feature that is not available to its reason and how to turn it on, with a snippet to copy', async () => {
    const user = userEvent.setup();
    serve(SCHEMAS);
    open();

    await user.click(await screen.findByRole('button', { name: /Schemas/ }));

    const detail = within(document.getElementById('feature-kafka.schemas-detail') as HTMLElement);
    expect(detail.getByText('No schema registry is configured.')).toBeInTheDocument();
    expect(detail.getByText('How to turn it on')).toBeInTheDocument();
    expect(detail.getByText('Give Rahdar the registry address.')).toBeInTheDocument();
    expect(detail.getByText(/schema\.registry\.url=/)).toBeInTheDocument();
    expect(await detail.findByRole('button', { name: /Copy/ })).toBeInTheDocument();
  });

  it('keeps a feature that works plainly in the list, not as something to open', async () => {
    serve(SCHEMAS);
    open();

    expect(await screen.findByRole('button', { name: /Consumer groups/ })).toBeDisabled();
  });

  it('filters to what is not available, and says so when nothing is', async () => {
    const user = userEvent.setup();
    serve({ 'kafka.groups': { label: 'Consumer groups', group: 'messaging', state: 'AVAILABLE' } });
    open();

    await screen.findByRole('button', { name: /Consumer groups/ });
    await user.click(screen.getByRole('radio', { name: 'Not available' }));

    expect(await screen.findByText('Everything is available')).toBeInTheDocument();
  });

  it('keeps what belongs to other systems behind a closed disclosure', async () => {
    const user = userEvent.setup();
    serve({
      routing: { label: 'Routes', group: 'resources', state: 'NOT_APPLICABLE', reason: 'Kafka has no routing.' },
      'kafka.groups': { label: 'Consumer groups', group: 'messaging', state: 'AVAILABLE' },
    });
    open();

    const toggle = await screen.findByRole('button', { name: /Not on/ });
    expect(toggle).toHaveAttribute('aria-expanded', 'false');
    await user.click(toggle);
    // The disclosure opens over a transition: the text is in the page before it is shown.
    await waitFor(() => expect(screen.getByText('Kafka has no routing.')).toBeVisible());
  });

  it('says when the list is from an earlier check, still being made, or withheld', async () => {
    serve(SCHEMAS, { stale: true, pending: true, redacted: true });
    open();

    expect(await screen.findByText('This list is from the last time Rahdar reached the cluster')).toBeInTheDocument();
    expect(screen.getByText('Rahdar is checking this cluster')).toBeInTheDocument();
    expect(screen.getByText('Some details are withheld')).toBeInTheDocument();
  });

  const DIVERTS = {
    'routing.manage': {
      label: 'Change diverts',
      group: 'messaging',
      access: 'WRITE',
      state: 'REFUSED',
      reason: "The broker refused this for the connection's account.",
      remedy: { kind: 'CREDENTIALS', text: 'Grant the account manage rights.', snippet: '<access method="create*"/>' },
    },
  } as const;

  it('says a refused feature in words, with what to grant, and keeps it under "Not available"', async () => {
    const user = userEvent.setup();
    serve({ ...DIVERTS, 'kafka.groups': { label: 'Consumer groups', group: 'messaging', state: 'AVAILABLE' } });
    open();

    const row = await screen.findByRole('button', { name: /Change diverts/ });
    expect(row).toHaveTextContent('Refused by the broker');
    await user.click(row);
    const detail = within(document.getElementById('feature-routing.manage-detail') as HTMLElement);
    expect(detail.getByText('What to grant')).toBeInTheDocument();
    expect(detail.getByText('Grant the account manage rights.')).toBeInTheDocument();

    await user.click(screen.getByRole('radio', { name: 'Not available' }));
    expect(screen.getByRole('button', { name: /Change diverts/ })).toBeInTheDocument();
    await waitFor(() => expect(screen.queryByRole('button', { name: /Consumer groups/ })).not.toBeInTheDocument());
  });

  it('checks the cluster again and shows what it then can do', async () => {
    const user = userEvent.setup();
    serve(DIVERTS);
    server.use(
      http.post('*/api/v1/clusters/k1/features/check', () => {
        serve({ 'routing.manage': { ...DIVERTS['routing.manage'], state: 'UNKNOWN', reason: '', remedy: null } });
        return HttpResponse.json({ answered: true, features: ledger({}, { assessedAt: '2026-12-12T09:00:05Z' }) });
      }),
    );
    open();

    const button = await screen.findByRole('button', { name: 'Check again' });
    // An assessment nobody asked for is not announced.
    for (const el of screen.getAllByRole('status')) expect(el).not.toHaveTextContent(/Assessed/);
    await user.click(button);

    await waitFor(() =>
      expect(screen.getByRole('button', { name: /Change diverts/ })).toHaveTextContent('Not yet tried'),
    );
    expect(screen.getByText('Checked')).toHaveAttribute('role', 'status');
    expect(screen.queryByText('The brokers did not answer, so nothing was checked')).toBeNull();
  });

  it('says nothing was checked when the brokers did not answer', async () => {
    const user = userEvent.setup();
    // Assessed a moment ago, which is no sign that this check was answered.
    const features = ledger(DIVERTS, { assessedAt: new Date().toISOString() });
    serve(DIVERTS, { assessedAt: features.assessedAt });
    server.use(
      http.post('*/api/v1/clusters/k1/features/check', () => HttpResponse.json({ answered: false, features })),
    );
    open();

    await user.click(await screen.findByRole('button', { name: 'Check again' }));

    expect(await screen.findByText('The brokers did not answer, so nothing was checked')).toBeInTheDocument();
    expect(screen.getByText('Nothing was checked')).toHaveAttribute('role', 'status');
    expect(screen.queryByText('Checked')).toBeNull();
  });

  it('says it was checked when the brokers answered with the same list, whatever this clock says', async () => {
    const user = userEvent.setup();
    const at = { assessedAt: '2026-12-12T09:00:00Z' };
    serve(DIVERTS, at);
    server.use(
      http.post('*/api/v1/clusters/k1/features/check', () =>
        HttpResponse.json({ answered: true, features: ledger(DIVERTS, at) }),
      ),
    );
    open();

    await user.click(await screen.findByRole('button', { name: 'Check again' }));

    expect(await screen.findByText('Checked')).toHaveAttribute('role', 'status');
    expect(screen.queryByText('The brokers did not answer, so nothing was checked')).toBeNull();
  });

  it('says so when the check failed', async () => {
    const user = userEvent.setup();
    serve(DIVERTS);
    server.use(
      http.post('*/api/v1/clusters/k1/features/check', () =>
        HttpResponse.json({ title: 'Conflict', detail: 'The database did not answer.' }, { status: 503 }),
      ),
    );
    open();

    await user.click(await screen.findByRole('button', { name: 'Check again' }));

    expect(await screen.findByText('The cluster was not checked')).toBeInTheDocument();
  });

  it('keeps the check visible and disabled, with why, for someone who may not edit the cluster', async () => {
    serve(DIVERTS, {}, ['cluster:read']);
    open();

    await waitFor(async () => expect(await screen.findByRole('button', { name: 'Check again' })).toBeDisabled());
    expect(screen.getByRole('button', { name: 'Why checking this cluster again is unavailable' })).toBeEnabled();
  });

  describe('the cluster mode', () => {
    const QUORUM = { 'kafka.quorum': { label: 'Controller quorum', group: 'observe', state: 'AVAILABLE' } } as const;

    it('states KRaft as a fact on a Kafka cluster', async () => {
      serve(QUORUM, { mode: 'KRaft' });
      open();
      expect(await screen.findByText('This cluster runs in KRaft mode.')).toBeInTheDocument();
    });

    it('states ZooKeeper mode and that Rahdar reaches it through its brokers', async () => {
      serve(QUORUM, { mode: 'ZooKeeper' });
      open();
      expect(
        await screen.findByText('This cluster runs in ZooKeeper mode. Rahdar reaches it through its brokers only.'),
      ).toBeInTheDocument();
    });

    it('says the mode is not known rather than guessing', async () => {
      serve(QUORUM, { mode: null });
      open();
      expect(await screen.findByText("The cluster's mode is not known.")).toBeInTheDocument();
    });

    it('says nothing of a mode for a cluster that is not Kafka', async () => {
      serve(
        { 'kafka.quorum': { label: 'Controller quorum', group: 'observe', state: 'NOT_APPLICABLE' } },
        { mode: null },
      );
      open();
      await screen.findByRole('radio', { name: 'Not available' });
      expect(screen.queryByText(/mode/i)).not.toBeInTheDocument();
    });
  });

  describe('features a ZooKeeper cluster does not have', () => {
    const KRAFT_ONLY = {
      'kafka.quorum': {
        label: 'Controller quorum',
        group: 'observe',
        state: 'NOT_APPLICABLE',
        reason: 'Only on KRaft clusters: ZooKeeper has no controller quorum.',
        remedy: { kind: 'CONFIGURATION', text: '', snippet: null, mediaType: null, cause: 'mode' },
      },
      'kafka.fenced-brokers': {
        label: 'Fenced brokers',
        group: 'observe',
        state: 'NOT_APPLICABLE',
        reason: 'Only on KRaft clusters: brokers are not fenced in ZooKeeper mode.',
        remedy: { kind: 'CONFIGURATION', text: '', snippet: null, mediaType: null, cause: 'mode' },
      },
    } as const;

    it('lists them in a group of their own, with why, after the features the cluster can offer', async () => {
      const user = userEvent.setup();
      serve({ ...SCHEMAS, ...KRAFT_ONLY }, { mode: 'ZooKeeper' });
      open();

      const group = await screen.findByRole('region', { name: 'Not in ZooKeeper mode' });
      expect(within(group).getByRole('heading', { level: 3, name: 'Not in ZooKeeper mode' })).toBeInTheDocument();
      expect(
        within(group).getByText(
          'This cluster runs in ZooKeeper mode. These features exist only on KRaft clusters, so they are not offered here.',
        ),
      ).toBeInTheDocument();
      expect(within(group).getAllByText('Not in this mode')).toHaveLength(2);
      await user.click(within(group).getByRole('button', { name: /Controller quorum/ }));
      expect(
        within(group).getByText('Only on KRaft clusters: ZooKeeper has no controller quorum.'),
      ).toBeInTheDocument();
      // They are not a gap an operator can close: "Not available" does not list them.
      await user.click(screen.getByRole('radio', { name: 'Not available' }));
      await waitFor(() =>
        expect(screen.queryByRole('region', { name: 'Not in ZooKeeper mode' })).not.toBeInTheDocument(),
      );
    });

    it('keeps the features of other systems apart, under a heading that fits any cluster', async () => {
      serve(
        {
          ...KRAFT_ONLY,
          'routing.other': {
            label: 'Routes',
            group: 'resources',
            state: 'NOT_APPLICABLE',
            reason: 'Kafka has no routing.',
          },
        },
        { mode: 'ZooKeeper' },
      );
      open();

      await screen.findByRole('region', { name: 'Not in ZooKeeper mode' });
      expect(screen.getByRole('button', { name: /^Not on this cluster · \d+ features/ })).toBeInTheDocument();
      const mode = screen.getByRole('region', { name: 'Not in ZooKeeper mode' });
      expect(within(mode).queryByText('Routes')).not.toBeInTheDocument();
    });
  });

  it('explains a feature the mode rules out without an empty paragraph', async () => {
    const user = userEvent.setup();
    serve({
      'kafka.quorum': {
        label: 'Controller quorum',
        group: 'observe',
        state: 'UNAVAILABLE',
        reason: 'The cluster runs ZooKeeper.',
        remedy: { kind: 'CONFIGURATION', text: '', snippet: null, mediaType: 'text/plain', cause: 'mode' },
      },
    });
    open();

    await user.click(await screen.findByRole('button', { name: /Controller quorum/ }));

    const detail = within(document.getElementById('feature-kafka.quorum-detail') as HTMLElement);
    expect(detail.getByText('The cluster runs ZooKeeper.')).toBeInTheDocument();
    expect(detail.getByText("This depends on the cluster's mode, not on its release or settings.")).toBeInTheDocument();
    const empty = Array.from(detail.getByText('What it depends on').parentElement?.querySelectorAll('p') ?? []).filter(
      (p) => p.textContent === '',
    );
    expect(empty).toHaveLength(0);
  });

  it('shows no "How to turn it on" when the driver names a missing release but gives no text', async () => {
    const user = userEvent.setup();
    serve({
      'kafka.streams-groups': {
        label: 'Streams groups',
        group: 'messaging',
        state: 'UNAVAILABLE',
        reason: 'Streams groups need streams.version finalized at 1 or more.',
        remedy: { kind: 'VERSION', text: '', snippet: null, mediaType: null },
      },
    });
    open();

    await user.click(await screen.findByRole('button', { name: /Streams groups/ }));

    const detail = within(document.getElementById('feature-kafka.streams-groups-detail') as HTMLElement);
    expect(detail.getByText('Streams groups need streams.version finalized at 1 or more.')).toBeInTheDocument();
    expect(detail.queryByText('How to turn it on')).not.toBeInTheDocument();
  });
});
