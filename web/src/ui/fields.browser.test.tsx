import { Fieldset, MultiSelect, Pill, TextInput } from '@mantine/core';
import { describe, expect, it } from 'vitest';
import { screen } from '@testing-library/react';

import { Frame, renderThemed, SCHEMES } from '../test/browser.tsx';

/** What theme.css makes of Mantine's fields, measured in Chromium: distances and heights no stylesheet shows. */

const box = (element: Element) => element.getBoundingClientRect();

describe('a field', () => {
  it('stands as far from its hint as the hint from its label', () => {
    renderThemed(
      <Frame width={640}>
        <TextInput label="Name" description="Optional. Shown beside the address." />
        <TextInput label="Address" />
      </Frame>,
      'light',
    );
    const hint = box(screen.getByText('Optional. Shown beside the address.'));
    expect(box(screen.getByLabelText('Name')).top - hint.bottom).toBeCloseTo(4, 0);
    expect(hint.top - box(screen.getByText('Name')).bottom).toBeCloseTo(4, 0);
    // A field with no hint is as far from its label.
    expect(box(screen.getByLabelText('Address')).top - box(screen.getByText('Address')).bottom).toBeCloseTo(4, 0);
  });

  it('is as tall with a pill in it as without', () => {
    const { container } = renderThemed(
      <Frame width={640}>
        <MultiSelect aria-label="None" data={['a', 'b']} />
        <MultiSelect aria-label="One" data={['a', 'b']} defaultValue={['a']} />
        <TextInput aria-label="Text" />
      </Frame>,
      'light',
    );
    const heights = [...container.querySelectorAll('.mantine-Input-input')].map((field) => box(field).height);
    expect(heights).toHaveLength(3);
    for (const height of heights) expect(height).toBeCloseTo(30, 0);
  });

  it('shares its edges with a frame round other fields', () => {
    renderThemed(
      <Frame width={640}>
        <TextInput label="Name" />
        <Fieldset legend="Headers">
          <TextInput label="Key" />
        </Fieldset>
      </Frame>,
      'light',
    );
    const field = box(screen.getByLabelText('Name'));
    const frame = box(screen.getByRole('group', { name: 'Headers' }));
    expect(frame.left).toBeCloseTo(field.left, 0);
    expect(frame.right).toBeCloseTo(field.right, 0);
  });
});

describe.each(SCHEMES)('a pill in the %s scheme', (scheme) => {
  it('has a shape of its own on the page', () => {
    renderThemed(<Pill>kafka-1:9092</Pill>, scheme);
    const pill = getComputedStyle(screen.getByText('kafka-1:9092').closest('.mantine-Pill-root')!).backgroundColor;
    const probe = document.createElement('div');
    probe.style.background = 'var(--as-surface)';
    document.body.append(probe);
    const page = getComputedStyle(probe).backgroundColor;
    probe.remove();
    expect(pill).not.toBe(page);
    expect(pill).not.toBe('rgba(0, 0, 0, 0)');
  });
});
