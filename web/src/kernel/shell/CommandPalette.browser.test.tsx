import { afterEach, describe, expect, it } from 'vitest';
import { act, screen } from '@testing-library/react';
import { userEvent } from 'vitest/browser';
import { Spotlight, spotlight } from '@mantine/spotlight';

import { StatusBadge } from '../../ui/StatusBadge.tsx';
import { axeViolations, renderThemed, SCHEMES } from '../../test/browser.tsx';
import { PALETTE_CLASSES } from './paletteClasses.ts';
import styles from './CommandPalette.module.css';

/**
 * The palette's rows as Chromium paints them, in both schemes, with the selected row a feature the cluster cannot do:
 * its dimmed words and its "Not on this cluster" tag must read at 4.5:1 on the selected fill.
 */
const ACTIONS = [
  {
    group: 'Configuration',
    actions: [
      {
        id: 'hidden',
        label: 'Schemas',
        description: 'No schema registry is configured.',
        rightSection: <StatusBadge tone="neutral">Not on this cluster</StatusBadge>,
        classNames: { actionLabel: styles.hiddenLabel },
      },
      { id: 'settings', label: 'Settings', description: 'Needs the cluster:write permission on this cluster' },
    ],
  },
];

afterEach(() => spotlight.close());

describe.each(SCHEMES)('the palette in the %s scheme', (scheme) => {
  it('has no accessibility violations with a hidden feature selected, and with another row beside it', async () => {
    renderThemed(
      <Spotlight
        actions={ACTIONS}
        classNames={PALETTE_CLASSES}
        searchProps={{ 'aria-label': 'Search views, clusters and subscriptions' }}
        transitionProps={{ duration: 0 }}
      />,
      scheme,
    );
    act(() => spotlight.open());
    await userEvent.type(await screen.findByRole('textbox'), 'sche');
    const row = await screen.findByRole('button', { name: /Schemas/ });
    expect(row).toHaveAttribute('data-selected', 'true');

    expect(await axeViolations(document.body)).toEqual([]);
  });
});
