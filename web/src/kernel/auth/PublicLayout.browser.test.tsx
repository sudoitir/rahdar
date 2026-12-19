import { useState } from 'react';
import { describe, expect, it } from 'vitest';
import { userEvent } from 'vitest/browser';
import { screen } from '@testing-library/react';

import { axeViolations, renderThemed, SCHEMES, settle } from '../../test/browser.tsx';
import { PublicLayout } from './PublicLayout.tsx';

/**
 * A sign-in in three steps of different heights: the password, the second factor with a notice above its form, and
 * the password again. The card is laid out by Chromium, so its height is measured.
 */
function Flow() {
  const [step, setStep] = useState<'password' | 'second'>('password');
  return (
    <PublicLayout
      title={step === 'password' ? 'Sign in' : 'Two-step verification'}
      description={step === 'password' ? 'Sign in to continue.' : 'Confirm it is you with a second step.'}
      step={step === 'second' ? { current: 2, total: 2 } : undefined}
    >
      {step === 'second' ? (
        <>
          <p>A notice that makes this step taller than the first. It says what happened, in words, and what to do.</p>
          <p>And a second paragraph of the same, so the difference in height is not a pixel.</p>
          <button type="button" onClick={() => setStep('password')}>
            Back
          </button>
        </>
      ) : (
        <button type="button" onClick={() => setStep('second')}>
          Continue
        </button>
      )}
    </PublicLayout>
  );
}

const card = () => screen.getByRole('heading', { level: 1 }).closest<HTMLElement>('[data-width]')!;
const heightOf = (element: HTMLElement) => element.getBoundingClientRect().height;

describe('PublicLayout in a real browser', () => {
  it('never makes its card shorter: the password, the second factor and the password again', async () => {
    renderThemed(<Flow />, 'light');
    await screen.findByRole('button', { name: 'Continue' });
    await settle(() => String(heightOf(card())));
    const heights = [heightOf(card())];
    const tops = [card().getBoundingClientRect().top];

    await userEvent.click(screen.getByRole('button', { name: 'Continue' }));
    await screen.findByRole('button', { name: 'Back' });
    await settle(() => String(heightOf(card())));
    heights.push(heightOf(card()));
    tops.push(card().getBoundingClientRect().top);

    await userEvent.click(screen.getByRole('button', { name: 'Back' }));
    await screen.findByRole('button', { name: 'Continue' });
    await settle(() => String(heightOf(card())));
    heights.push(heightOf(card()));
    tops.push(card().getBoundingClientRect().top);

    expect(heights[1]).toBeGreaterThan(heights[0]);
    expect(heights[2]).toBeGreaterThanOrEqual(heights[1] - 0.5);
    // Anchored at the top: growing moved nothing above it.
    expect(Math.abs(tops[1] - tops[0])).toBeLessThanOrEqual(0.5);
    expect(Math.abs(tops[2] - tops[0])).toBeLessThanOrEqual(0.5);
  });

  it.each(SCHEMES)('has no accessibility violations in the %s scheme', async (scheme) => {
    const { container } = renderThemed(<Flow />, scheme);
    await screen.findByRole('button', { name: 'Continue' });

    expect(await axeViolations(container)).toEqual([]);
  });
});
