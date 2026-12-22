import { createMemoryHistory, createRootRoute, createRouter, RouterProvider } from '@tanstack/react-router';
import { expect, it } from 'vitest';
import { screen } from '@testing-library/react';

import { Frame, renderThemed, settle } from '../../test/browser.tsx';
import { NameWithMark } from './cells.tsx';

const NAME = 'payments.eu-central.ledger.postings.v2.backlog-over-its-limit';

/** The name of an alert is a link to it: too long for its cell, it shortens in its middle and keeps its end. */
it('shortens a long alert name inside its cell instead of cutting it at the edge', async () => {
  const root = createRootRoute({
    component: () => (
      <Frame width={240} height={80}>
        <div data-testid="cell" style={{ inlineSize: 220, overflow: 'hidden', whiteSpace: 'nowrap' }}>
          <NameWithMark name={NAME} clusterId="c1" alert={7} />
        </div>
      </Frame>
    ),
  });
  const router = createRouter({ routeTree: root, history: createMemoryHistory({ initialEntries: ['/'] }) });
  const { container } = renderThemed(<RouterProvider router={router as never} />, 'light');
  const link = await screen.findByRole('link');
  await settle(() => String(container.querySelectorAll('[data-ellipsis]').length));

  const cell = screen.getByTestId('cell').getBoundingClientRect();
  expect(link.getBoundingClientRect().right).toBeLessThanOrEqual(cell.right + 0.5);
  expect(container.querySelector('[data-ellipsis]')).not.toBeNull();
  expect(link).toHaveAccessibleName(NAME);
});
