import { useLayoutEffect, useState, type CSSProperties, type ReactNode } from 'react';
import { Button, Title, useComputedColorScheme } from '@mantine/core';
import { IconSettings } from '@tabler/icons-react';

import { StatusBadge } from '../StatusBadge.tsx';
import { ICON } from '../icons.ts';
import { COLOUR_RAMPS, RAMP_STEPS, TOKEN_SECTIONS, type TokenEntry } from './registry.ts';
import classes from './gallery.module.css';

/**
 * The value each custom property has now, read from the document so a token section cannot drift from the theme.
 * It reads again when the colour scheme changes, because most of them differ by scheme.
 */
function useResolved(names: readonly string[]): Record<string, string> {
  const scheme = useComputedColorScheme('light');
  const [values, setValues] = useState<Record<string, string>>({});
  const key = names.join(' ');
  useLayoutEffect(() => {
    const style = getComputedStyle(document.documentElement);
    setValues(Object.fromEntries(key.split(' ').map((name) => [name, style.getPropertyValue(name).trim()])));
  }, [key, scheme]);
  return values;
}

/** A custom property set inline, which the module's classes read; the module itself holds no colour or length. */
const via = (name: string, value: string) => ({ [name]: value }) as CSSProperties;

function Group({ title, children }: Readonly<{ title: string; children: ReactNode }>) {
  return (
    <div className={classes.group}>
      <h3 className={classes.groupTitle}>{title}</h3>
      {children}
    </div>
  );
}

function Token({ entry, value, mark }: Readonly<{ entry: TokenEntry; value: string | undefined; mark: ReactNode }>) {
  return (
    <div className={classes.token}>
      {mark}
      <div className={classes.cell}>
        <span className={classes.tokenName}>{entry.name}</span>
        <span className={classes.tokenValue}>{value || 'not set'}</span>
        <span className={classes.tokenUse}>{entry.use}</span>
      </div>
    </div>
  );
}

const colourMark = (name: string) => <div className={classes.chip} style={via('--swatch', `var(${name})`)} />;

function Ramps() {
  const names = COLOUR_RAMPS.flatMap((ramp) => RAMP_STEPS.map((step) => `--mantine-color-${ramp}-${step}`));
  const values = useResolved(names);
  return (
    <div className={classes.stack}>
      <p className={classes.caption}>
        The ramps are the same in both schemes; the roles below them pick a step per scheme. `gray` is the ink ramp and
        `dark` the dark scheme's ink.
      </p>
      {COLOUR_RAMPS.map((ramp) => (
        <Group key={ramp} title={ramp}>
          <div className={classes.ramp}>
            {RAMP_STEPS.map((step) => {
              const name = `--mantine-color-${ramp}-${step}`;
              return (
                <div key={step} className={classes.rampStep}>
                  {colourMark(name)}
                  <span className={classes.caption}>
                    {step} {values[name]}
                  </span>
                </div>
              );
            })}
          </div>
        </Group>
      ))}
    </div>
  );
}

function List({ entries, mark }: Readonly<{ entries: readonly TokenEntry[]; mark: (entry: TokenEntry) => ReactNode }>) {
  const values = useResolved(entries.map((entry) => entry.name));
  return (
    <div className={classes.tokens}>
      {entries.map((entry) => (
        <Token key={entry.name} entry={entry} value={values[entry.name]} mark={mark(entry)} />
      ))}
    </div>
  );
}

function Tones() {
  const tones = [
    ['Info', 'info'],
    ['Warning', 'warning'],
    ['Danger', 'danger'],
  ] as const;
  return (
    <div className={classes.stack}>
      <Group title="Badges">
        <div className={classes.row}>
          <StatusBadge>Neutral</StatusBadge>
          {tones.map(([label, tone]) => (
            <StatusBadge key={tone} tone={tone}>
              {label}
            </StatusBadge>
          ))}
        </div>
      </Group>
      <Group title="Foreground, background and edge of each tone">
        {tones.map(([label, tone]) => (
          <div key={tone} className={classes.toneRow}>
            <span>{label}</span>
            {['fg', 'bg', 'border'].map((part) => (
              <div key={part} className={classes.chip} style={via('--swatch', `var(--as-tone-${tone}-${part})`)} />
            ))}
          </div>
        ))}
      </Group>
      <List entries={TOKEN_SECTIONS.tones} mark={(entry) => colourMark(entry.name)} />
    </div>
  );
}

const SIZES = ['xs', 'sm', 'md', 'lg', 'xl'] as const;
const WEIGHTS = ['regular', 'medium', 'strong', 'display'] as const;

function TypeScale() {
  return (
    <div className={classes.stack}>
      <Group title="Size">
        {SIZES.map((size) => (
          <div key={size} className={classes.sample} data-size={size}>
            <span className={classes.sampleText}>{size}: Queue ORDERS has 12 400 messages waiting</span>
          </div>
        ))}
      </Group>
      <Group title="Weight">
        {WEIGHTS.map((weight) => (
          <div key={weight} className={classes.sample} data-weight={weight}>
            <span className={classes.sampleText}>{weight}: Queue ORDERS has 12 400 messages waiting</span>
          </div>
        ))}
      </Group>
      <Group title="Headings">
        {([1, 2, 3, 4, 5, 6] as const).map((order) => (
          <Title key={order} order={order}>
            h{order}: Cluster overview
          </Title>
        ))}
      </Group>
      <Group title="Tracking and monospace">
        <div className={classes.sample} data-tracking="tight" data-size="xl">
          <span className={classes.sampleText}>Tight tracking on a large heading</span>
        </div>
        <div className={classes.sample} data-tracking="label" data-size="xs">
          <span className={classes.sampleText}>Label tracking</span>
        </div>
        <span className={classes.mono}>orders.eu-west.0123456789 ILl1 O0</span>
      </Group>
      <List entries={TOKEN_SECTIONS.type} mark={() => <span aria-hidden="true" />} />
    </div>
  );
}

function Spacing() {
  return (
    <List
      entries={TOKEN_SECTIONS.spacing}
      mark={(entry) => <div className={classes.spaceBar} style={via('--length', `var(${entry.name})`)} />}
    />
  );
}

function Edges() {
  const radii = TOKEN_SECTIONS.edges.filter((entry) => entry.name.includes('radius'));
  const widths = TOKEN_SECTIONS.edges.filter((entry) => entry.name.includes('border-w'));
  const shadows = TOKEN_SECTIONS.edges.filter((entry) => entry.name.includes('elevation'));
  const other = TOKEN_SECTIONS.edges.filter((entry) => entry.name.includes('focus'));
  return (
    <div className={classes.stack}>
      <Group title="Radius">
        <List
          entries={radii}
          mark={(entry) => <div className={classes.radiusBox} style={via('--length', `var(${entry.name})`)} />}
        />
      </Group>
      <Group title="Border widths">
        <List
          entries={widths}
          mark={(entry) => <div className={classes.widthBar} style={via('--length', `var(${entry.name})`)} />}
        />
      </Group>
      <Group title="Elevation">
        <List
          entries={shadows}
          mark={(entry) => <div className={classes.shadowBox} style={via('--shadow', `var(${entry.name})`)} />}
        />
      </Group>
      <Group title="Focus ring">
        <List entries={other} mark={() => <span className={classes.focusBox}>Focus</span>} />
        <Button variant="default" autoFocus={false}>
          Tab here to see the ring on a control
        </Button>
      </Group>
    </div>
  );
}

function Icons() {
  const values = useResolved(TOKEN_SECTIONS.icons.map((entry) => entry.name));
  return (
    <div className={classes.stack}>
      {(Object.keys(ICON) as (keyof typeof ICON)[]).map((size) => {
        const name = `--as-icon-${size}`;
        return (
          <div key={size} className={classes.iconBox}>
            <IconSettings size={ICON[size]} aria-hidden="true" />
            <span className={classes.tokenName}>
              ICON.{size} / {name}
            </span>
            <span className={classes.tokenValue}>{values[name]}</span>
          </div>
        );
      })}
    </div>
  );
}

function Motion() {
  const [run, setRun] = useState(false);
  const entries = TOKEN_SECTIONS.motion;
  const values = useResolved(entries.map((entry) => entry.name));
  return (
    <div className={classes.stack}>
      <Button variant="default" onClick={() => setRun((value) => !value)} aria-pressed={run}>
        Replay
      </Button>
      {['fast', 'base', 'slow'].map((speed) => (
        <div key={speed} className={classes.cell}>
          <span className={classes.tokenName}>
            --as-duration-{speed}: {values[`--as-duration-${speed}`]}
          </span>
          <div
            className={classes.track}
            data-run={run}
            style={{ ...via('--duration', `var(--as-duration-${speed})`), ...via('--ease', 'var(--as-ease-out)') }}
          >
            <div className={classes.dot} />
          </div>
        </div>
      ))}
      <List entries={entries} mark={() => <span aria-hidden="true" />} />
    </div>
  );
}

/** One section of the token page: what the registry names, drawn from the live custom properties. */
export function TokenSection({ section }: Readonly<{ section: string }>) {
  switch (section) {
    case 'colour-ramps':
      return <Ramps />;
    case 'surfaces':
      return <List entries={TOKEN_SECTIONS.surfaces} mark={(entry) => colourMark(entry.name)} />;
    case 'tones':
      return <Tones />;
    case 'type':
      return <TypeScale />;
    case 'spacing':
      return <Spacing />;
    case 'edges':
      return <Edges />;
    case 'icons':
      return <Icons />;
    case 'motion':
      return <Motion />;
    default:
      return <List entries={TOKEN_SECTIONS.charts} mark={(entry) => colourMark(entry.name)} />;
  }
}
