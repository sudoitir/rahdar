import { screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it, vi } from 'vitest';

import { renderWithProviders } from '../../test/render.tsx';
import { NotRefreshed } from './NotRefreshed.tsx';
import { ApiError } from './request.ts';
import { unreadable } from './unreadable.ts';

const read = { isError: false, error: null, data: [1] as unknown };

describe('a refresh that failed', () => {
  it('leaves what was read, unless it was never read, is gone or is no longer allowed', () => {
    const failed = new ApiError(503, { title: 'Unavailable' });
    expect(unreadable(read)).toBe(false);
    expect(unreadable({ ...read, isError: true, error: failed })).toBe(false);
    expect(unreadable({ isError: true, error: failed, data: undefined })).toBe(true);
    expect(unreadable({ ...read, isError: true, error: new ApiError(403, { title: 'Forbidden' }) })).toBe(true);
    expect(unreadable({ ...read, isError: true, error: new ApiError(404, { title: 'Not found' }) })).toBe(true);
  });

  it('is said over the content, with when it was read and a way to try again', async () => {
    const refetch = vi.fn(() => Promise.resolve());
    const query = { ...read, isError: true, dataUpdatedAt: Date.now(), isFetching: false, refetch };
    renderWithProviders(<NotRefreshed query={query} />);
    expect(screen.getByRole('status')).toHaveTextContent(
      /The last refresh failed\. This was read at \d{2}:\d{2}:\d{2}\./,
    );
    await userEvent.click(screen.getByRole('button', { name: 'Retry' }));
    expect(refetch).toHaveBeenCalledOnce();
  });

  it('says nothing while reads succeed, or before the first one did', () => {
    const query = { ...read, dataUpdatedAt: 1, isFetching: false, refetch: () => Promise.resolve() };
    renderWithProviders(<NotRefreshed query={query} />);
    renderWithProviders(<NotRefreshed query={{ ...query, isError: true, data: undefined }} />);
    expect(screen.queryByRole('status')).not.toBeInTheDocument();
  });
});
