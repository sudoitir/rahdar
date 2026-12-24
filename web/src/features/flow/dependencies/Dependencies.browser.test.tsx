import { useState } from 'react';
import { describe, expect, it } from 'vitest';
import { screen } from '@testing-library/react';
import { userEvent } from 'vitest/browser';

import { axeViolations, renderThemed, SCHEMES, settle } from '../../../test/browser.tsx';
import { DependencyDiagram } from './DependencyDiagram.tsx';
import { VIEW } from './fixtures.ts';

function Diagram() {
  const [open, setOpen] = useState<string>();
  return (
    <main style={{ inlineSize: '60rem' }}>
      <DependencyDiagram view={VIEW} open={open} whatOf={(t) => t.type} onOpen={setOpen} />
      <p>Open: {open ?? 'nothing'}</p>
    </main>
  );
}

/** The library turns the pointer off on nodes it does not manage itself, which only a real browser shows. */
describe.each(SCHEMES)('the dependency diagram in %s', (scheme) => {
  it('opens a thing by pointer and by keyboard, and stays readable', async () => {
    renderThemed(<Diagram />, scheme);
    const group = await screen.findByRole('button', { name: /billing\/orders/ });
    await settle(() => JSON.stringify(group.getBoundingClientRect()));

    await userEvent.click(group);
    expect(group).toHaveAttribute('aria-pressed', 'true');
    expect(screen.getByText(/^Open:/)).toHaveTextContent('SUBSCRIPTION:c1::billing/orders');
    expect(await axeViolations(document.body)).toEqual([]);

    screen.getByRole('button', { name: /shop/ }).focus();
    await userEvent.keyboard('{Enter}');
    expect(screen.getByText(/^Open:/)).toHaveTextContent('APPLICATION::CLIENT_ID:shop');
  });
});
