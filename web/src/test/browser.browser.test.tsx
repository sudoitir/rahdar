import { screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { axeViolations, renderThemed } from './browser.tsx';

describe('axeViolations, in a real browser', () => {
  it('judges what a fade ends on, not a moment on the way', async () => {
    const { container } = renderThemed(<p>Over its limit</p>, 'dark');
    screen.getByText('Over its limit').animate([{ opacity: 0.2 }, { opacity: 1 }], 400);

    expect(await axeViolations(container)).toEqual([]);
  });

  it('does not wait for a pulse that never ends', async () => {
    const { container } = renderThemed(<p>Loading</p>, 'dark');
    screen.getByText('Loading').animate([{ opacity: 0.99 }, { opacity: 1 }], { duration: 400, iterations: Infinity });

    expect(await axeViolations(container)).toEqual([]);
  });
});
