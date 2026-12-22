import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Button, MantineProvider } from '@mantine/core';
import { createMemoryHistory, createRootRoute, createRouter, RouterProvider } from '@tanstack/react-router';
import { describe, expect, it } from 'vitest';

import { PermissionGate } from './PermissionGate.tsx';

const blocked = { kind: 'blocked', reason: 'You do not have the permission.' } as const;

function gate(verdict: Parameters<typeof PermissionGate>[0]['verdict']) {
  return render(
    <MantineProvider>
      <PermissionGate verdict={verdict} what="creating a queue">
        <Button disabled={verdict.kind === 'blocked'}>New queue</Button>
      </PermissionGate>
    </MantineProvider>,
  );
}

describe('PermissionGate', () => {
  it('renders only the control when it is allowed', () => {
    gate({ kind: 'allowed', uncertain: false });
    expect(screen.getByRole('button', { name: 'New queue' })).toBeEnabled();
    expect(screen.queryByRole('button', { name: /unavailable/ })).toBeNull();
  });

  it('keeps the blocked control visible and disabled, with a separate explanation button', () => {
    gate(blocked);
    const control = screen.getByRole('button', { name: 'New queue' });
    const why = screen.getByRole('button', { name: 'Why creating a queue is unavailable' });
    expect(control).toBeDisabled();
    expect(control.contains(why)).toBe(false);
    expect(why.contains(control)).toBe(false);
  });

  it('leads on from the reason, by keyboard', async () => {
    const user = userEvent.setup();
    const page = createRootRoute({
      component: () => (
        <PermissionGate
          verdict={{ ...blocked, link: { label: 'See what to grant', to: '/clusters/c1/settings' } }}
          what="creating a queue"
        >
          <Button disabled>New queue</Button>
        </PermissionGate>
      ),
    });
    render(
      <MantineProvider>
        <RouterProvider router={createRouter({ routeTree: page, history: createMemoryHistory() }) as never} />
      </MantineProvider>,
    );
    const why = await screen.findByRole('button', { name: 'Why creating a queue is unavailable' });
    why.focus();
    await user.keyboard('{Enter}');

    const link = await screen.findByRole('link', { name: 'See what to grant' });
    expect(link).toHaveAttribute('href', '/clusters/c1/settings');
    await waitFor(() => expect(link).toHaveFocus());
    expect(screen.getByRole('dialog', { hidden: true })).toHaveAccessibleDescription(blocked.reason);
    await user.keyboard('{Escape}');
    await waitFor(() => expect(why).toHaveFocus());
  });

  it('opens the reason from the keyboard', async () => {
    const user = userEvent.setup();
    gate(blocked);
    await user.tab();
    expect(screen.getByRole('button', { name: 'Why creating a queue is unavailable' })).toHaveFocus();
    await user.keyboard('{Enter}');
    expect(await screen.findByText('You do not have the permission.')).toBeInTheDocument();
  });
});
