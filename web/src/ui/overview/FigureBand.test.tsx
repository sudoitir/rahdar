import { describe, expect, it } from 'vitest';
import { screen, within } from '@testing-library/react';

import { renderWithProviders } from '../../test/render.tsx';
import { packBand } from './bandLayout.ts';
import { FigureBand, type Figure } from './FigureBand.tsx';

const fig = (over: Partial<Figure> = {}): Figure => ({
  key: 'k',
  label: 'Messages waiting',
  value: '12,400',
  state: 'exact',
  ...over,
});

const tile = (label: string) => screen.getByText(label).closest('dl') as HTMLElement;

describe('FigureBand', () => {
  it('shows an exact figure with its unit in a band named by its label', () => {
    renderWithProviders(<FigureBand label="Key figures" figures={[fig({ unit: 'msg/s' })]} />);
    const band = screen.getByRole('region', { name: 'Key figures' });
    expect(within(band).getByRole('definition')).toHaveTextContent('12,400msg/s');
  });

  it('says "at least" for an estimate, with its reason under it', () => {
    renderWithProviders(
      <FigureBand
        label="Key figures"
        figures={[fig({ state: 'estimate', atLeast: true, reason: '2 subscriptions did not report.' })]}
      />,
    );
    expect(screen.getByText('at least 12,400')).toBeVisible();
    expect(screen.getByRole('definition', { description: '2 subscriptions did not report.' })).toBeInTheDocument();
  });

  it.each([
    ['not-reported', 'Not reported'],
    ['withheld', 'Withheld'],
    ['unavailable', 'Unavailable'],
  ] as const)('says %s in words with its reason, never 0', (state, word) => {
    renderWithProviders(<FigureBand label="Key figures" figures={[fig({ state, value: null, reason: 'Why not.' })]} />);
    expect(within(tile('Messages waiting')).getByText(word)).toBeVisible();
    expect(screen.getByRole('definition', { description: 'Why not.' })).toBeInTheDocument();
    expect(screen.queryByText('0')).not.toBeInTheDocument();
  });

  it('shows a real zero as 0', () => {
    renderWithProviders(<FigureBand label="Key figures" figures={[fig({ label: 'Dead letters', value: '0' })]} />);
    expect(within(tile('Dead letters')).getByText('0')).toBeVisible();
  });

  it('makes the label the link, one tab stop per tile', () => {
    renderWithProviders(
      <FigureBand label="Key figures" figures={[fig({ link: { label: 'x', to: '/clusters/c1/dead-letters' } })]} />,
    );
    const link = screen.getByRole('link', { name: 'Messages waiting' });
    expect(link).toHaveAttribute('href', '/clusters/c1/dead-letters');
    expect(screen.getAllByRole('link')).toHaveLength(1);
  });

  it('drops the detail of a figure that is not known: its reason is the line under it', () => {
    renderWithProviders(
      <FigureBand
        label="Current values"
        figures={[fig({ state: 'unavailable', value: null, reason: 'Not sampled.', detail: 'no comparison' })]}
      />,
    );
    expect(screen.getByText('Not sampled.')).toBeInTheDocument();
    expect(screen.queryByText('no comparison')).not.toBeInTheDocument();
  });

  it('spans two tracks when it carries a trend, with its reading in words and a detail line', () => {
    renderWithProviders(
      <FigureBand
        label="Key figures"
        figures={[
          fig({
            label: 'Messages added',
            value: '182.5',
            spark: { values: [1, 2, null, 4], description: 'Messages added over the last hour: latest 4' },
            detail: 'last hour',
          }),
        ]}
      />,
    );
    expect(screen.getByText('Messages added').closest('div[data-wide]')).not.toBeNull();
    expect(screen.getByText('last hour')).toBeVisible();
  });

  it('says Fewer than two samples when a trend has too few, instead of drawing or showing a figure', () => {
    renderWithProviders(
      <FigureBand
        label="Key figures"
        figures={[
          fig({
            label: 'Messages added',
            value: '3',
            spark: { values: [3, null], description: 'd' },
            detail: 'last hour',
          }),
        ]}
      />,
    );
    expect(screen.getByText('Unavailable')).toBeVisible();
    expect(screen.getByText('Fewer than two samples so far.')).toBeInTheDocument();
    expect(screen.queryByRole('img')).not.toBeInTheDocument();
  });

  it('marks warn and danger tiles without changing their words', () => {
    renderWithProviders(<FigureBand label="Key figures" figures={[fig({ tone: 'danger', value: '0 of 6' })]} />);
    expect(screen.getByText('0 of 6').closest('div[data-tone]')).toHaveAttribute('data-tone', 'danger');
  });

  it('is busy while loading and shows no figure and no Unavailable', () => {
    renderWithProviders(
      <FigureBand label="Key figures" figures={[fig({ state: 'unavailable', value: null, reason: 'Why.' })]} loading />,
    );
    expect(screen.getByText('Loading')).toBeInTheDocument();
    expect(screen.queryByText('Unavailable')).not.toBeInTheDocument();
    expect(screen.queryByText('Why.')).not.toBeInTheDocument();
  });
});

describe('packBand', () => {
  const seven = [false, false, false, false, true, false, false];

  it('puts every figure in one row when they fit, the trend on two tracks', () => {
    expect(packBand(seven, 11)).toEqual({ columns: 8, spans: [1, 1, 1, 1, 2, 1, 1] });
  });

  it("gives up the trend's second track before it wraps a row", () => {
    expect(packBand(seven, 7)).toEqual({ columns: 7, spans: [1, 1, 1, 1, 1, 1, 1] });
  });

  it("wraps into even rows, and the last row's spare track goes to its trend", () => {
    expect(packBand(seven, 6)).toEqual({ columns: 4, spans: [1, 1, 1, 1, 2, 1, 1] });
  });

  it('gives the spare tracks to the last figure when the last row has no trend', () => {
    expect(packBand(seven, 3)).toEqual({ columns: 3, spans: [1, 1, 1, 1, 1, 1, 3] });
  });

  it('never leaves an orphan or a hole: every row adds up to the columns', () => {
    for (let max = 1; max <= 12; max += 1) {
      for (let count = 1; count <= 9; count += 1) {
        const wide = Array.from({ length: count }, (_, i) => i === 2);
        const { columns, spans } = packBand(wide, max);
        expect(columns).toBeLessThanOrEqual(Math.max(max, 1));
        expect(spans.reduce((a, b) => a + b, 0) % columns).toBe(0);
      }
    }
  });

  it('says a reason every unknown figure shares once, under the band, as its description', () => {
    const reason = 'No node answers now, so the last values read are not current.';
    renderWithProviders(
      <FigureBand
        label="Key figures"
        figures={[
          fig({ key: 'a', label: 'Messages waiting', value: null, state: 'unavailable', reason }),
          fig({ key: 'b', label: 'Consumers', value: null, state: 'unavailable', reason }),
        ]}
      />,
    );
    expect(screen.getAllByText(reason)).toHaveLength(1);
    expect(screen.getByRole('region', { name: 'Key figures' })).toHaveAccessibleDescription(reason);
    expect(screen.getAllByText('Unavailable')).toHaveLength(2);
  });

  it('keeps each reason in its cell when the unknown figures differ in why', () => {
    renderWithProviders(
      <FigureBand
        label="Key figures"
        figures={[
          fig({ key: 'a', label: 'In flight', value: null, state: 'not-reported', reason: 'No in-flight count.' }),
          fig({ key: 'b', label: 'Messages added', value: null, state: 'not-reported', reason: 'No rate.' }),
        ]}
      />,
    );
    expect(within(tile('In flight')).getByText('No in-flight count.')).toBeInTheDocument();
    expect(within(tile('Messages added')).getByText('No rate.')).toBeInTheDocument();
  });

  it('makes a linked figure one tab stop named by the figure', () => {
    renderWithProviders(
      <FigureBand
        label="Key figures"
        figures={[fig({ link: { label: 'Messages waiting', to: '/clusters/c1/subscriptions' } })]}
      />,
    );
    const band = screen.getByRole('region', { name: 'Key figures' });
    expect(within(band).getAllByRole('link')).toHaveLength(1);
    expect(within(band).getByRole('link', { name: 'Messages waiting' })).toHaveAttribute(
      'href',
      '/clusters/c1/subscriptions',
    );
  });
});
