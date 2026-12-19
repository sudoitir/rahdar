import { describe, expect, it } from 'vitest';
import { screen } from '@testing-library/react';

import { renderWithProviders } from '../../test/render.tsx';
import { PublicLayout } from './PublicLayout.tsx';

describe('PublicLayout', () => {
  it('is one main landmark with the product name and one top-level heading', () => {
    renderWithProviders(
      <PublicLayout title="Sign in" description="Sign in to continue.">
        <p>The form.</p>
      </PublicLayout>,
    );

    expect(screen.getAllByRole('main')).toHaveLength(1);
    expect(screen.getByRole('main')).toHaveTextContent('Rahdar');
    expect(screen.getAllByRole('heading', { level: 1 })).toHaveLength(1);
    expect(screen.getByRole('heading', { level: 1, name: 'Sign in' })).toBeInTheDocument();
    expect(screen.getByText('Sign in to continue.')).toBeInTheDocument();
    expect(screen.getByText('The form.')).toBeInTheDocument();
  });

  it('says which step of how many when it is given, and nothing when it is not', () => {
    const { rerender } = renderWithProviders(
      <PublicLayout title="Two-step verification" step={{ current: 2, total: 2 }}>
        <p>The code.</p>
      </PublicLayout>,
    );
    expect(screen.getByText('Step 2 of 2')).toBeInTheDocument();

    rerender(
      <PublicLayout title="Sign in">
        <p>The form.</p>
      </PublicLayout>,
    );
    expect(screen.queryByText(/Step \d of \d/)).toBeNull();
  });

  it('renders the footer below the card, and no footer when there is none', () => {
    const { rerender } = renderWithProviders(
      <PublicLayout title="Set up two-step verification" width="wide" footer={<button type="button">Sign out</button>}>
        <p>Enrol.</p>
      </PublicLayout>,
    );
    const footer = screen.getByRole('button', { name: 'Sign out' });
    expect(footer).toBeInTheDocument();
    // After the card, not in it: the heading's card does not contain it.
    expect(screen.getByRole('heading', { level: 1 }).closest('[data-width]')).not.toContainElement(footer);

    rerender(
      <PublicLayout title="Set up two-step verification" width="wide">
        <p>Enrol.</p>
      </PublicLayout>,
    );
    expect(screen.queryByRole('button', { name: 'Sign out' })).toBeNull();
  });

  it('is as wide as the screen needs: narrow for a form, wide for enrolment', () => {
    const { rerender } = renderWithProviders(
      <PublicLayout title="Sign in">
        <p>The form.</p>
      </PublicLayout>,
    );
    expect(screen.getByRole('heading', { level: 1 }).closest('[data-width]')).toHaveAttribute('data-width', 'narrow');

    rerender(
      <PublicLayout title="Set up two-step verification" width="wide">
        <p>Enrol.</p>
      </PublicLayout>,
    );
    expect(screen.getByRole('heading', { level: 1 }).closest('[data-width]')).toHaveAttribute('data-width', 'wide');
  });
});
