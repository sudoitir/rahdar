import type { ReactNode } from 'react';
import { describe, expect, it, vi } from 'vitest';
import { screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { ApiError } from '../api/request.ts';
import { renderWithProviders } from '../../test/render.tsx';

// A plain anchor: the router is not under test.
vi.mock('@tanstack/react-router', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  Link: ({ children, to, ...rest }: { children: ReactNode; to: string }) => (
    <a href={to} {...rest}>
      {children}
    </a>
  ),
}));

const { RouteError } = await import('./RouteError.tsx');

describe('RouteError', () => {
  it('is the page: one top-level heading naming the failure', () => {
    renderWithProviders(<RouteError error={new Error('boom')} />);
    expect(screen.getAllByRole('heading', { level: 1 })).toHaveLength(1);
    expect(screen.getByRole('heading', { level: 1, name: 'This view failed to load' })).toBeInTheDocument();
  });

  it('names the cause and the next step of a refused request, and retries through the router', async () => {
    const reset = vi.fn();
    renderWithProviders(
      <RouteError error={new ApiError(403, { title: 'Forbidden', permission: 'subscriptions:read' })} reset={reset} />,
    );
    expect(screen.getByRole('alert')).toHaveTextContent(
      'Your role does not include the subscriptions:read permission.',
    );
    // A missing permission is not helped by trying again, so no retry is offered.
    expect(screen.queryByRole('button', { name: 'Retry' })).not.toBeInTheDocument();

    const again = vi.fn();
    renderWithProviders(<RouteError error={new ApiError(503, { title: 'Unavailable' })} reset={again} />);
    await userEvent.click(screen.getByRole('button', { name: 'Retry' }));
    expect(again).toHaveBeenCalledOnce();
  });

  it('shows the message of a view that crashed and offers to try again', async () => {
    const reset = vi.fn();
    renderWithProviders(<RouteError error={new Error('Cannot read properties of undefined.')} reset={reset} />);
    expect(screen.getByRole('region')).toHaveTextContent(
      'Cannot read properties of undefined. Try again; if it happens again, send this message to an administrator.',
    );
    await userEvent.click(screen.getByRole('button', { name: 'Try again' }));
    expect(reset).toHaveBeenCalledOnce();
  });

  it('reads whatever was thrown, even a string', () => {
    renderWithProviders(<RouteError error="plain text" />);
    expect(screen.getByRole('region')).toHaveTextContent('plain text');
  });

  it('moves focus to the heading on arrival', () => {
    renderWithProviders(<RouteError error={new Error('boom')} />);
    expect(screen.getByRole('heading', { level: 1, name: 'This view failed to load' })).toHaveFocus();
  });

  it('leads out to the estate from a failed request and from a defect, as the one action when nothing else helps', () => {
    const { unmount } = renderWithProviders(
      <RouteError
        error={new ApiError(403, { title: 'Forbidden', permission: 'subscriptions:read' })}
        reset={vi.fn()}
      />,
    );
    // No retry for a refusal: the way out is the page's one action, and is filled.
    expect(screen.getByRole('link', { name: 'Go to the estate' })).toHaveAttribute('href', '/');
    expect(screen.getByRole('link', { name: 'Go to the estate' })).toHaveAttribute('data-variant', 'filled');
    unmount();

    renderWithProviders(<RouteError error={new Error('boom')} reset={vi.fn()} />);
    // A defect with a way to try again: Try again leads, and the way out is the secondary one.
    expect(screen.getByRole('button', { name: 'Try again' })).toHaveAttribute('data-variant', 'filled');
    expect(screen.getByRole('link', { name: 'Go to the estate' })).toHaveAttribute('data-variant', 'default');
  });
});
