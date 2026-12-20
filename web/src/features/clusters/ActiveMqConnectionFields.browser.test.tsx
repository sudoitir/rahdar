import { describe, expect, it } from 'vitest';
import { useForm } from '@mantine/form';
import { screen } from '@testing-library/react';

import { renderThemed, settle } from '../../test/browser.tsx';
import { activeMqEmpty, nodeRow } from './activemqConnection.ts';
import { ActiveMqConnectionFields } from './ActiveMqConnectionFields.tsx';

function Harness() {
  const form = useForm({
    initialValues: { ...activeMqEmpty(), nodes: [nodeRow({ name: 'broker-a' }), nodeRow({ name: 'broker-b' })] },
  });
  return <ActiveMqConnectionFields form={form} />;
}

/** The start edge of what a button shows: its box, less the padding its label sits in from it. */
const contentStart = (button: HTMLElement) =>
  button.getBoundingClientRect().left + Number.parseFloat(getComputedStyle(button).paddingInlineStart);

describe('the Classic connection fields', () => {
  it('start the Remove node and Add a node buttons on the edge of the field labels beside them', async () => {
    renderThemed(<Harness />, 'light');
    const label = await screen.findByText('Node 1 name');
    const remove = screen.getByRole('button', { name: 'Remove node 1' });
    const add = screen.getByRole('button', { name: 'Add a node' });
    await settle(() => `${remove.getBoundingClientRect().left}:${add.getBoundingClientRect().left}`);

    const edge = label.getBoundingClientRect().left;
    // Outside the node's box, the button stands where the account's fields do.
    const outside = screen.getByText('User name').getBoundingClientRect().left;
    expect(contentStart(remove)).toBeCloseTo(edge, 0);
    expect(contentStart(add)).toBeCloseTo(outside, 0);
  });
});
