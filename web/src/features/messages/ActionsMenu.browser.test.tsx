import { Menu } from '@mantine/core';
import { screen, waitFor } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { userEvent } from 'vitest/browser';

import { renderWithProviders } from '../../test/render.tsx';
import { ActionsMenu } from './ActionsMenu.tsx';

describe('ActionsMenu', () => {
  it('opens from the keyboard with the focus on its first item, and gives it back', async () => {
    renderWithProviders(
      <ActionsMenu>
        <Menu.Item>Export</Menu.Item>
      </ActionsMenu>,
    );
    const button = screen.getByRole('button', { name: 'Actions' });
    for (let turn = 0; turn < 2; turn++) {
      button.focus();
      await userEvent.keyboard('{Enter}');
      await waitFor(() => expect(screen.getByRole('menuitem', { name: 'Export' })).toHaveFocus());
      await userEvent.keyboard('{Escape}');
      await waitFor(() => expect(button).toHaveFocus());
      await waitFor(() => expect(screen.queryByRole('menuitem', { name: 'Export' })).not.toBeInTheDocument());
    }
  });
});
