import { describe, expect, it } from 'vitest';
import { screen } from '@testing-library/react';

import { renderThemed, settle } from '../../test/browser.tsx';
import { FreshnessMarkView } from './FreshnessMark.tsx';
import type { FreshnessState } from './useFreshnessState.ts';

/** The everyday states, whose words the mark reserves; Reconnecting widens it leftwards, into the space before it. */
const STATES: FreshnessState[] = ['live', 'polling', 'offline', 'paused'];

/** The mark's box as Chromium lays it out: it must be as wide in every state, or the header's controls beside it move. */
describe('FreshnessMark in a real browser', () => {
  it('is one width in every everyday state', async () => {
    const widths: number[] = [];
    for (const state of STATES) {
      const { unmount } = renderThemed(
        <FreshnessMarkView
          state={state}
          updatedAt={new Date('2026-01-01T14:02:11Z')}
          pending={false}
          observed={1}
          paused={state === 'paused'}
          onTogglePause={() => undefined}
        />,
        'light',
      );
      const box = (await screen.findByRole('group', { name: /^Data / })).parentElement!;
      await settle(() => String(box.getBoundingClientRect().width));
      widths.push(box.getBoundingClientRect().width);
      unmount();
    }

    expect(new Set(widths.map((w) => w.toFixed(1))).size).toBe(1);
  });

  it('keeps a short word against its pause control, with the spare room before the dot', async () => {
    renderThemed(
      <FreshnessMarkView
        state="live"
        updatedAt={new Date('2026-01-01T14:02:11Z')}
        pending={false}
        observed={1}
        paused={false}
        onTogglePause={() => undefined}
      />,
      'light',
    );
    const mark = await screen.findByRole('group', { name: 'Data live' });
    const word = screen.getByText('Live');
    await settle(() => String(mark.getBoundingClientRect().width));
    expect(word.getBoundingClientRect().right).toBeCloseTo(mark.getBoundingClientRect().right, 0);
    expect(word.getBoundingClientRect().left).toBeGreaterThan(mark.getBoundingClientRect().left + 8);
  });
});
