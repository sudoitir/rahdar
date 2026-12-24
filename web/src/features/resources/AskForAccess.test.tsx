import { beforeEach, describe, expect, it, vi } from 'vitest';
import { http, HttpResponse } from 'msw';
import { screen } from '@testing-library/react';

import { renderWithProviders } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';

vi.mock('@tanstack/react-router', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  Link: ({ children, search }: { children: React.ReactNode; search?: unknown }) => (
    <a href={`/requests?${JSON.stringify(search)}`}>{children}</a>
  ),
}));
vi.mock('../../kernel/manifest.ts', async (importOriginal) => ({
  ...(await importOriginal<typeof import('../../kernel/manifest.ts')>()),
  useManifestFeature: () => ({ enabled: true }),
}));

const { AskForAccess } = await import('./AskForAccess.tsx');

const kind = (id: string) => ({ id, resourceClass: 'SUBSCRIPTION', label: { singular: 'Queue' }, verbs: [] });

beforeEach(() => {
  server.use(
    http.get('*/api/v1/clusters/c1', () =>
      HttpResponse.json({ id: 'c1', name: 'eu-west-artemis', kinds: [kind('artemis.queue'), kind('rabbitmq.quorum')] }),
    ),
  );
});

const asked = async (id: string) => {
  renderWithProviders(<AskForAccess clusterId="c1" id={id} />);
  const href = (await screen.findByRole('link', { name: 'Ask for access' })).getAttribute('href') ?? '';
  return JSON.parse(href.slice(href.indexOf('?') + 1));
};

describe('AskForAccess', () => {
  it('asks for the name and the kind, not for the id', async () => {
    expect(await asked('artemis.queue/orders.events')).toEqual({
      ask: 'c1',
      kind: 'artemis.queue',
      access: true,
      name: 'orders.events',
    });
  });

  it('leaves the name open where the id has several parts', async () => {
    expect(await asked('rabbitmq.quorum/%2F/orders.events')).toEqual({
      ask: 'c1',
      kind: 'rabbitmq.quorum',
      access: true,
    });
  });
});
