import { beforeEach, describe, expect, it, vi } from 'vitest';
import { http, HttpResponse } from 'msw';
import { screen, waitFor } from '@testing-library/react';

import { manifestView } from '../../test/manifest.ts';
import { renderWithProviders } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';

vi.mock('@tanstack/react-router', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  Link: ({ children, to, search }: { children: React.ReactNode; to?: string; search?: Record<string, string> }) => (
    <a href={`${to}?${new URLSearchParams(search)}`}>{children}</a>
  ),
}));

const { RequestButton } = await import('./RequestButton.tsx');

let answered = 0;
const access = (permissions: string[], patterns: string[]) =>
  http.get('*/api/v1/me/access', () => {
    answered += 1;
    return HttpResponse.json({
      permissions,
      anywhere: permissions,
      teams: [],
      createPatterns: { subscription: [], destination: patterns },
    });
  });

beforeEach(() => {
  answered = 0;
  server.use(
    http.get('*/api/v1/clusters/c1', () =>
      HttpResponse.json({
        id: 'c1',
        name: 'us-east-kafka',
        kinds: [
          {
            id: 'kafka.topic',
            resourceClass: 'DESTINATION',
            label: { singular: 'Topic', plural: 'Topics' },
            partitioned: true,
            verbs: ['create'],
          },
        ],
      }),
    ),
  );
});

const show = () => renderWithProviders(<RequestButton clusterId="c1" type="destination" noun="topic" />);

describe('the request button', () => {
  it('takes who may create nothing here to a request for this cluster', async () => {
    server.use(access([], []));
    show();
    expect(await screen.findByRole('link', { name: 'Request a topic' })).toHaveAttribute(
      'href',
      '/requests?ask=c1&kind=kafka.topic',
    );
  });

  it.each([
    ['may create anywhere', ['destination:create'], []],
    ['may create under a pattern', [], ['orders.#']],
  ])('is not there for who %s', async (_, permissions, patterns) => {
    server.use(access(permissions, patterns));
    show();
    await waitFor(() => expect(answered).toBeGreaterThan(1));
    expect(screen.queryByRole('link')).not.toBeInTheDocument();
  });

  it('is not there where requests are switched off', async () => {
    server.use(
      access([], []),
      http.get('*/api/v1/manifest', () => HttpResponse.json(manifestView(['requests']))),
    );
    show();
    await waitFor(() => expect(answered).toBeGreaterThan(1));
    expect(screen.queryByRole('link')).not.toBeInTheDocument();
  });
});
