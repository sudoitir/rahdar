import { describe, expect, it, vi } from 'vitest';
import { http, HttpResponse } from 'msw';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { renderWithProviders } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';
import { notify } from '../../ui/notify.ts';

vi.mock('@tanstack/react-router', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  useParams: () => ({ clusterId: 'c1', subscriptionName: 'ORDERS' }),
  useNavigate: () => () => {},
}));

const { SendMessage } = await import('./SendMessage.tsx');

describe('the Send message dialog footer', () => {
  it('ends in Cancel then "Send message", the last row of the dialog, both at the default size', async () => {
    renderWithProviders(<SendMessage clusterId="c1" subscriptionName="ORDERS" opened onClose={vi.fn()} />);

    const dialog = await screen.findByRole('dialog');
    const buttons = within(dialog).getAllByRole('button');
    const names = buttons.map((b) => b.textContent);
    expect(names.slice(-2)).toEqual(['Cancel', 'Send message']);
    expect(within(dialog).getByRole('button', { name: 'Send message' })).toBeInTheDocument();
    // Neither is the compact size the old footer used.
    for (const button of buttons.slice(-2)) expect(button).not.toHaveAttribute('data-size', 'xs');
  });

  it('says it is sending while the request is in flight, and cannot be pressed twice', async () => {
    let release: () => void = () => {};
    const held = new Promise<void>((resolve) => {
      release = resolve;
    });
    server.use(
      http.post('*/api/v1/clusters/c1/resources/artemis.queue/ORDERS/messages', async () => {
        await held;
        return HttpResponse.json({ affectedCount: 1, node: 'n1' });
      }),
    );
    const user = userEvent.setup();
    renderWithProviders(<SendMessage clusterId="c1" subscriptionName="ORDERS" opened onClose={vi.fn()} />);

    await user.type(await screen.findByRole('textbox', { name: 'Content' }), 'hello');
    await user.click(screen.getByRole('button', { name: 'Send message' }));

    await waitFor(() => expect(screen.getByRole('button', { name: 'Send message' })).toBeDisabled());
    release();
  });

  it('closes, keeps nothing typed and links to the request when the message is held for approval', async () => {
    server.use(
      http.post('*/api/v1/clusters/c1/resources/artemis.queue/ORDERS/messages', () =>
        HttpResponse.json(
          { outcome: 'held', heldOperation: { id: 'h1', summary: 'Send 1 message to ORDERS on c1' } },
          { status: 202, headers: { 'X-Rahdar-Held-Operation': 'h1' } },
        ),
      ),
    );
    const held = vi.spyOn(notify, 'held');
    const onClose = vi.fn();
    const user = userEvent.setup();
    renderWithProviders(<SendMessage clusterId="c1" subscriptionName="ORDERS" opened onClose={onClose} />);

    await user.type(await screen.findByRole('textbox', { name: 'Content' }), 'hello');
    await user.click(screen.getByRole('button', { name: 'Send message' }));

    await waitFor(() => expect(onClose).toHaveBeenCalled());
    expect(held).toHaveBeenCalledWith(expect.objectContaining({ id: 'h1' }));
    expect(screen.getByRole('textbox', { name: 'Content' })).toHaveValue('');
    held.mockRestore();
  });
});
