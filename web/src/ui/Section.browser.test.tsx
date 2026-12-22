import type { ReactNode } from 'react';
import { Button, SegmentedControl } from '@mantine/core';
import { describe, expect, it } from 'vitest';
import { screen } from '@testing-library/react';

import { axeViolations, Frame, renderThemed, SCHEMES } from '../test/browser.tsx';
import { Section, SectionDescription } from './Section.tsx';

const section = (variant: 'plain' | 'card') => (
  <Section
    title="Retention"
    description="How long each store keeps what it holds."
    actions={<button type="button">Edit</button>}
    variant={variant}
  >
    <Section title="Audit log" headingLevel={3}>
      <p>Seven days.</p>
    </Section>
  </Section>
);

describe('Section', () => {
  describe.each(SCHEMES)('in the %s scheme', (scheme) => {
    it.each(['plain', 'card'] as const)('has no accessibility violations as a %s block', async (variant) => {
      const { container } = renderThemed(<Frame width={960}>{section(variant)}</Frame>, scheme);
      expect(await axeViolations(container)).toEqual([]);
    });
  });

  it('is a region named by its heading, with the nested one a level below', () => {
    renderThemed(<Frame width={960}>{section('plain')}</Frame>, 'light');
    expect(screen.getByRole('region', { name: 'Retention' })).toBeInTheDocument();
    expect(screen.getByRole('heading', { level: 2, name: 'Retention' })).toBeInTheDocument();
    expect(screen.getByRole('heading', { level: 3, name: 'Audit log' })).toBeInTheDocument();
  });

  it('keeps its actions on the end side of the heading', () => {
    renderThemed(<Frame width={960}>{section('plain')}</Frame>, 'light');
    const region = screen.getByRole('region', { name: 'Retention' }).getBoundingClientRect();
    const heading = screen.getByRole('heading', { level: 2 }).getBoundingClientRect();
    const action = screen.getByRole('button', { name: 'Edit' }).getBoundingClientRect();
    expect(heading.left).toBeCloseTo(region.left, 0);
    expect(action.right).toBeCloseTo(region.right, 0);
  });

  it('keeps its heading, and the line under it, on one height with a control beside it or without', () => {
    const top = (actions?: ReactNode) => {
      const { unmount } = renderThemed(
        <Frame width={960}>
          <Section title="Users" description="Who can sign in." actions={actions}>
            <p>Six users.</p>
          </Section>
        </Frame>,
        'light',
      );
      const tops = ['Users', 'Who can sign in.', 'Six users.'].map(
        (words) => screen.getByText(words).getBoundingClientRect().top,
      );
      const control = screen.queryByRole('button')?.getBoundingClientRect();
      const heading = screen.getByRole('heading').getBoundingClientRect();
      unmount();
      return { tops, middle: control && control.top + control.height / 2 - (heading.top + heading.height / 2) };
    };
    const [plain, button, segments] = [
      top(),
      top(<Button>New user</Button>),
      top(<SegmentedControl data={['All', 'Local']} />),
    ];
    expect(button.tops).toEqual(plain.tops);
    expect(segments.tops).toEqual(plain.tops);
    // Their words stand on one line.
    expect(button.middle).toBeCloseTo(0, 0);
  });

  it('gives a control the same space to what follows it, and to the edges of a card', () => {
    renderThemed(
      <Frame width={960}>
        <Section title="Plain" actions={<Button>Add</Button>}>
          <div>Under it.</div>
        </Section>
        <Section title="Card" variant="card" actions={<Button>Edit</Button>}>
          <div>In it.</div>
        </Section>
      </Frame>,
      'light',
    );
    const rect = (element: Element) => element.getBoundingClientRect();
    expect(
      rect(screen.getByText('Under it.')).top - rect(screen.getByRole('button', { name: 'Add' })).bottom,
    ).toBeCloseTo(12, 0);
    const card = rect(screen.getByRole('region', { name: 'Card' }));
    const edit = rect(screen.getByRole('button', { name: 'Edit' }));
    expect(edit.top - card.top).toBeCloseTo(21, 0);
    expect(card.right - edit.right).toBeCloseTo(21, 0);
  });

  it('sets a line its content brings as near to the heading as its own', () => {
    renderThemed(
      <Frame width={960}>
        <Section title="Own" description="Said by the section." />
        <Section title="Brought">
          <SectionDescription>Said by its content.</SectionDescription>
        </Section>
      </Frame>,
      'light',
    );
    const gap = (heading: string, line: string) =>
      screen.getByText(line).getBoundingClientRect().top - screen.getByText(heading).getBoundingClientRect().bottom;
    expect(gap('Brought', 'Said by its content.')).toBeCloseTo(gap('Own', 'Said by the section.'), 1);
  });

  it('frames the card variant as a bordered panel inset by one spacing step', () => {
    renderThemed(<Frame width={960}>{section('card')}</Frame>, 'light');
    const region = screen.getByRole('region', { name: 'Retention' });
    const style = getComputedStyle(region);
    expect(Number.parseFloat(style.borderInlineStartWidth)).toBe(1);
    expect(Number.parseFloat(style.paddingInlineStart)).toBeGreaterThan(0);
    const heading = screen.getByRole('heading', { level: 2 }).getBoundingClientRect();
    expect(heading.left - region.getBoundingClientRect().left).toBeCloseTo(
      Number.parseFloat(style.paddingInlineStart) + 1,
      0,
    );
  });
});
