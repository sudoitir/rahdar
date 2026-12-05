import { describe, expect, it, vi } from 'vitest';
import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { renderWithProviders } from '../../test/render.tsx';

vi.mock('@tanstack/react-router', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  Link: ({ children, to, ...rest }: { children: React.ReactNode; to?: string; className?: string }) => (
    <a href={to} {...rest}>
      {children}
    </a>
  ),
}));

const { Panel } = await import('./Panel.tsx');

const ABOUT = 'Every cluster you may read, worst first.';

describe('Panel', () => {
  it('is a region named by its title, with the age, the bound and the link to the full view', () => {
    renderWithProviders(
      <Panel title="Needs attention" about={ABOUT} asOf="Read 6s ago" bound="8 of 23" to="/alerts" linkLabel="Alerts">
        <p>body</p>
      </Panel>,
    );
    const region = screen.getByRole('region', { name: 'Needs attention' });
    expect(region).toHaveTextContent('Read 6s ago');
    expect(region).toHaveTextContent('8 of 23');
    expect(screen.getByRole('link', { name: 'Alerts' })).toHaveAttribute('href', '/alerts');
  });

  it('gives the explanation to a keyboard: described by the button, opened by Enter, closed by Escape', async () => {
    const user = userEvent.setup();
    renderWithProviders(<Panel title="Needs attention" about={ABOUT} />);
    const button = screen.getByRole('button', { name: 'About Needs attention' });
    expect(button).toHaveAccessibleDescription(ABOUT);

    await user.tab();
    expect(button).toHaveFocus();
    await user.keyboard('{Enter}');
    expect(await screen.findByRole('dialog', { name: 'About Needs attention' })).toHaveTextContent(ABOUT);
    await user.keyboard('{Escape}');
    await waitFor(() =>
      expect(screen.queryByRole('dialog', { name: 'About Needs attention' })).not.toBeInTheDocument(),
    );
    expect(button).toHaveFocus();
  });
});
