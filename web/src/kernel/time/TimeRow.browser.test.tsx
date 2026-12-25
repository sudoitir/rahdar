import { Button, SegmentedControl, Select, TextInput } from '@mantine/core';
import { expect, it } from 'vitest';

import { Frame, renderThemed, SCHEMES } from '../../test/browser.tsx';
import { Toolbar } from '../../ui/Toolbar.tsx';
import { TimeControl } from './TimeControl.tsx';

/** Where the boxes of the row stand: the fields' own boxes, not their labels. */
function boxes(container: HTMLElement) {
  return [
    ...container.querySelectorAll(
      'input:not([type="radio"], [type="hidden"]), [role="group"][aria-label="Time"], [data-box]',
    ),
  ].map((el) => {
    const { top, bottom } = el.getBoundingClientRect();
    return { top, bottom };
  });
}

/**
 * The time field in a row of filters. A browser that finds no text line inside the group of buttons lines the
 * field up on its label instead, half a row too low; `contain` takes that line away in the browser we test with.
 */
it.each(
  SCHEMES.flatMap((scheme) =>
    [undefined, { range: '1h' }].flatMap((window) => [
      { scheme, window, contain: 'none' },
      { scheme, window, contain: 'layout' },
    ]),
  ),
)(
  'stands level with the filters beside it ($scheme, window $window, contain $contain)',
  ({ scheme, window, contain }) => {
    const shown = {
      window,
      from: undefined,
      to: undefined,
      live: true,
      choose: () => undefined,
    } as unknown as Parameters<typeof TimeControl>[0]['shown'];
    const { container } = renderThemed(
      <Frame width={1200}>
        <Toolbar
          label="Filters"
          start={
            <>
              <Select label="Action" size="xs" data={['Purge']} />
              <TextInput label="User" size="xs" />
              <TimeControl shown={shown} anyTime label="Time" />
              <TimeControl shown={shown} anyTime />
              <SegmentedControl data-box size="xs" data={['All', 'Mine']} />
              <Button data-box size="xs">
                Export
              </Button>
            </>
          }
        />
      </Frame>,
      scheme,
    );
    for (const group of container.querySelectorAll<HTMLElement>('[role="group"][aria-label="Time"]')) {
      group.style.contain = contain;
    }

    const [first, ...rest] = boxes(container);
    expect(rest).toHaveLength(5);
    // Less than a pixel is how a text line's height rounds.
    for (const box of rest) {
      expect(Math.abs(box.top - first!.top)).toBeLessThan(1);
      expect(Math.abs(box.bottom - first!.bottom)).toBeLessThan(1);
    }
  },
);
