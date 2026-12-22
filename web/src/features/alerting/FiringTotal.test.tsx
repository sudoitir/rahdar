import { describe, expect, it, vi } from 'vitest';
import { http, HttpResponse } from 'msw';
import { screen } from '@testing-library/react';

import { renderWithProviders } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';

vi.mock('@tanstack/react-router', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  Link: ({ children, to, ...rest }: { children: React.ReactNode; to: string }) => (
    <a href={to} {...rest}>
      {children}
    </a>
  ),
}));

const { FiringTotal } = await import('./FiringTotal.tsx');

describe('FiringTotal', () => {
  it.each([
    [1, '1 alert'],
    [3, '3 alerts'],
  ])('is named by the words it shows first, so saying them presses it (%i)', async (firing, words) => {
    server.use(
      http.get('*/api/v1/alerts/firing/counts', () =>
        HttpResponse.json({ data: [{ clusterId: 'c1', firing }], page: 1, pageSize: 50, count: 1, hasNext: false }),
      ),
    );
    renderWithProviders(<FiringTotal />);
    const link = await screen.findByRole('link');
    expect(link).toHaveTextContent(words);
    expect(link).toHaveAccessibleName(`${words} firing: open Alerts`);
  });
});
