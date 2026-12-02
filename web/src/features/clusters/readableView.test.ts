import { describe, expect, it } from 'vitest';

import { FIT_PAD, READABLE, readableView } from './readableView.ts';

const frame = { width: 800, height: 480 };

describe('readableView', () => {
  it('centres a diagram that fits with room to spare, at natural size, and does not call it cropped', () => {
    const view = readableView(frame.width, frame.height, { width: 400, height: 300 });
    expect(view.cropped).toBe(false);
    expect(view.zoom).toBe(1);
    expect(view.x).toBe((frame.width - 400) / 2);
  });

  it('shrinks a diagram that is only a little wide, down to the readable size, and does not call it cropped', () => {
    // 760 px of room: this fits at 0.86, which is above the floor.
    const view = readableView(frame.width, frame.height, { width: 760 / 0.86, height: 300 });
    expect(view.cropped).toBe(false);
    expect(view.zoom).toBeGreaterThanOrEqual(READABLE);
  });

  it('opens a diagram too wide for the frame at the readable size, from its start, and says it is cropped', () => {
    const view = readableView(frame.width, frame.height, { width: 1400, height: 300 });
    expect(view.cropped).toBe(true);
    expect(view.zoom).toBe(READABLE);
    expect(view.x).toBe(FIT_PAD);
    expect(view.y).toBe(FIT_PAD);
  });

  it('counts the height too', () => {
    expect(readableView(frame.width, frame.height, { width: 400, height: 900 }).cropped).toBe(true);
  });
});
