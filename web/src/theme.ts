import {
  Accordion,
  Anchor,
  Collapse,
  createTheme,
  defaultVariantColorsResolver,
  Drawer,
  Menu,
  Modal,
  Notification,
  Popover,
  Progress,
  Tooltip,
  type CSSVariablesResolver,
  type MantineColorsTuple,
  type VariantColorsResolver,
  type MantineTransition,
} from '@mantine/core';
import { ICON } from './ui/icons.ts';

// ─────────────────────────────────────────────────────────────────────────────
// Three-layer tokens (ADR-0157).
//
//   primitive  → this file: colour tuples, the type scale, spacing, radius, shadows and `other`
//   semantic   → CSS custom properties in theme.css (--as-surface, --as-danger…)
//   component  → each component reads semantic vars, never a raw primitive
//
// Keep raw colour values out of components. If you need a new colour, add it here or as a
// semantic var in theme.css, not inline. Components that need a number in JavaScript read it
// from `useMantineTheme().other`, never by importing this file.
// ─────────────────────────────────────────────────────────────────────────────

/** Ink: neutrals with a petrol tint, from the mark’s own night. ink-3 is the hairline, ink-4 a control’s edge (3:1 on every surface and row tint), ink-6 dimmed text, ink-9 text. */
const ink: MantineColorsTuple = [
  '#F7FAFB',
  '#EDF3F5',
  '#DFE9EC',
  '#CEDADE',
  '#687E86',
  '#5C7179',
  '#4C6068',
  '#33454C',
  '#1B2A30',
  '#0B1418',
] as unknown as MantineColorsTuple;

/** Ink on dark: dark-0 text, dark-2 dimmed, dark-3 a control’s edge, dark-5 the hairline and hover, dark-7 the page. */
const inkDark: MantineColorsTuple = [
  '#E4EEF0',
  '#C6D5D9',
  '#93A9B0',
  '#6E858D',
  '#536970',
  '#1D2D34',
  '#111D23',
  '#0B1418',
  '#081014',
  '#050B0E',
] as unknown as MantineColorsTuple;

/**
 * Teal: the one accent, the mark’s own. Step 6 is the fill in both schemes (white label 5.0:1, 3.1:1 on the dark
 * overlay) and step 5 its hover. As a mark it is step 4 on dark and step 7 on light; as the text of a link, step 4 on
 * dark and step 8 on light, which holds 4.5:1 on a selected row too.
 */
const teal: MantineColorsTuple = [
  '#EAF7F9',
  '#CDECF1',
  '#9EDAE4',
  '#5FCBDC',
  '#22B8CF',
  '#0C8094',
  '#0B7A8D',
  '#0B7285',
  '#0A6878',
  '#06414C',
] as unknown as MantineColorsTuple;

/** Amber: at risk. Step 4 on dark, step 7 on light, each 1.5:1 lighter than signal's, so the two differ in more than hue. */
const amber: MantineColorsTuple = [
  '#FDF4E3',
  '#FBE6C2',
  '#F7D79E',
  '#F4C677',
  '#F2B95C',
  '#C98A24',
  '#A86200',
  '#8C5100',
  '#6B4000',
  '#472A00',
] as unknown as MantineColorsTuple;

/** Signal: failed, down, destructive. Step 4 on dark, step 7 on light. */
const signal: MantineColorsTuple = [
  '#FFF2F0',
  '#FFE0DC',
  '#FFC6BF',
  '#FFA99E',
  '#FA7466',
  '#E85B4E',
  '#CC352B',
  '#891310',
  '#6E0F0C',
  '#4F0A08',
] as unknown as MantineColorsTuple;

/**
 * Petrol: what a lane carries, information, and the quiet series of a chart: data that is neither chosen nor wrong. It
 * shares the accent's hue, so where the two are read against each other petrol is a clear step lighter or darker.
 */
const petrol: MantineColorsTuple = [
  '#EFF4F6',
  '#DAE5E9',
  '#BACCD2',
  '#9DB4BC',
  '#86A0A9',
  '#7B8F95',
  '#547079',
  '#47616A',
  '#334A52',
  '#22343B',
] as unknown as MantineColorsTuple;

/** Orchid: numbers in code, the third series of a chart and the ordered ramp of a latency chart, nowhere else. */
const orchid: MantineColorsTuple = [
  '#FCF4FA',
  '#F5E1F0',
  '#EEC6E4',
  '#E3A8D5',
  '#D68AC6',
  '#C26BB1',
  '#A44A94',
  '#8B397C',
  '#6D2961',
  '#501A47',
] as unknown as MantineColorsTuple;

/**
 * The lines of a chart that are equals, such as one for each cluster: blue, green, rose, violet and olive, steps 0 to 4
 * on dark and 5 to 9 on light. None is near the accent or a tone, and every two of them stay apart in the three common
 * kinds of colour blindness (OKLab distance 0.11 at the least), which a sixth hue would not.
 */
const line: MantineColorsTuple = [
  '#2080F1',
  '#8AC77D',
  '#B54481',
  '#D1A0DC',
  '#797A08',
  '#288DE5',
  '#225C13',
  '#CD5A97',
  '#6D2C7B',
  '#8E8F2B',
] as unknown as MantineColorsTuple;

/** The two surfaces that are not on a ramp: a menu or dialog is the lightest surface of the dark scheme. */
const OVERLAY = { light: '#FFFFFF', dark: '#18272E' };
const RAISED_LIGHT = '#FFFFFF';
const PAGE_LIGHT = '#F7FAFB';

const other = {
  density: {
    compact: { rowH: 28, pad: 8 },
    comfortable: { rowH: 36, pad: 12 },
  },
  motion: { fast: 120, base: 180, slow: 240 },
  z: { sticky: 2, header: 10, nav: 20 },
  layout: { navW: 220, navRailW: 56 },
};

const FONT_FALLBACK = 'system-ui, -apple-system, "Segoe UI", Roboto, sans-serif';
const MONO_FALLBACK = 'ui-monospace, "SF Mono", Menlo, Consolas, monospace';

/** The console's one easing curve; theme.css defines it next to the durations. */
const EASE = 'var(--as-ease-out)';

/**
 * A surface that grows from where it opens: a dialog from its centre, a dropdown from its trigger
 * (theme.css points each dropdown's `transform-origin` at the side it opened from). It starts at 0.96,
 * not from nothing, so it reads as arriving rather than zooming.
 */
const grow: MantineTransition = {
  in: { opacity: 1, transform: 'scale(1)' },
  out: { opacity: 0, transform: 'scale(0.96)' },
  transitionProperty: 'opacity, transform',
};

/** A dropdown leaves faster than it arrives: it is out of the way the moment it is done with. */
const DROPDOWN_EXIT_MS = 100;

const dialogTitle = {
  fontSize: 'var(--mantine-h3-font-size)',
  fontWeight: 'var(--mantine-h3-font-weight)',
  lineHeight: 'var(--mantine-h3-line-height)',
} as const;

/**
 * A filled control in the accent lifts on hover (teal-5, lighter than the fill) where Mantine would darken it:
 * the lift reads in both schemes and stays inside the luminance band of the fill. The `danger` variant is the
 * tone: tinted background, tone text, an edge mixed from the two; it never fills solid, because the dark
 * scheme's tone text cannot carry a white label.
 */
const variantColorResolver: VariantColorsResolver = (input) => {
  if (input.variant === 'danger') {
    const edge = 'color-mix(in srgb, var(--as-tone-danger-fg) 55%, var(--as-tone-danger-bg))';
    return {
      background: 'var(--as-tone-danger-bg)',
      hover: 'color-mix(in srgb, var(--as-tone-danger-fg) 14%, var(--as-tone-danger-bg))',
      color: 'var(--as-tone-danger-fg)',
      hoverColor: 'var(--as-tone-danger-fg)',
      border: `var(--as-border-w) solid ${edge}`,
    };
  }
  const resolved = defaultVariantColorsResolver(input);
  const accent = input.color === undefined || ['teal', 'blue', 'iris'].includes(input.color);
  if (input.variant === 'filled' && accent) return { ...resolved, hover: 'var(--mantine-color-teal-5)' };
  return resolved;
};

export const theme = createTheme({
  primaryColor: 'teal',
  variantColorResolver,
  // One fill shade in both schemes: Mantine resolves `autoContrast` once, from the light shade, into an
  // inline label colour, so a fill that changed shade with the scheme would keep the other scheme's label.
  // Teal-6 carries a white label at 4.9:1 and stands at 3.2:1 against the overlay dark surface; its hover,
  // teal-5, lifts it and keeps both floors (theme.contrast.test.ts measures the band).
  primaryShade: 6,
  // The label of every filled control (Button, ActionIcon, Badge, Avatar) is white or black, whichever
  // measures higher. 0.179 is where the two contrast ratios are equal (4.58:1); Mantine's default of 0.3
  // leaves a white label at 3:1 on a mid-tone fill.
  autoContrast: true,
  luminanceThreshold: 0.179,
  colors: {
    ink,
    gray: ink,
    dark: inkDark,
    teal,
    amber,
    signal,
    petrol,
    orchid,
    line,
    // Mantine's own names for the same three tones, so a control that still asks for "red" gets signal.
    blue: teal,
    yellow: amber,
    red: signal,
    // The names of the ramps teal and petrol replaced. They are for installed plugins only: the design-system guard
    // refuses them in the console's own code (ADR-0286).
    iris: teal,
    lagoon: petrol,
  },
  defaultRadius: 'sm',
  radius: { xs: '0.125rem', sm: '0.1875rem', md: '0.25rem', lg: '0.375rem', xl: '0.5rem' },
  spacing: { xxs: '0.125rem', xs: '0.25rem', sm: '0.5rem', md: '0.75rem', lg: '1rem', xl: '1.5rem', xxl: '2rem' },
  // Weight is a token: the hierarchy comes from the weight axis of the one typeface (ADR-0286).
  fontWeights: { regular: '400', medium: '500', bold: '700', strong: '600', display: '700' },
  fontSizes: { xs: '0.75rem', sm: '0.8125rem', md: '0.875rem', lg: '1rem', xl: '1.375rem' },
  lineHeights: { xs: '1.35', sm: '1.4', md: '1.45', lg: '1.5', xl: '1.4' },
  shadows: {
    xs: '0 1px 2px rgba(5, 16, 20, 0.08)',
    sm: '0 1px 3px rgba(5, 16, 20, 0.12), 0 1px 2px rgba(5, 16, 20, 0.08)',
    md: '0 4px 12px rgba(5, 16, 20, 0.16), 0 1px 3px rgba(5, 16, 20, 0.1)',
    lg: '0 12px 28px rgba(5, 16, 20, 0.2), 0 2px 6px rgba(5, 16, 20, 0.12)',
    xl: '0 20px 44px rgba(5, 16, 20, 0.28), 0 4px 10px rgba(5, 16, 20, 0.14)',
  },
  // Every Mantine transition — the console's disclosure included — is disabled when
  // the operating system says to reduce motion. Doing it here rather than per
  // component means a new component honours it by default rather than by review.
  respectReducedMotion: true,
  // The two typefaces are bundled (fonts.css); the fallback faces beside them carry the metrics of the
  // real ones, so the swap does not move the layout.
  fontFamily: `'Rahdar Sans', 'Rahdar Sans Fallback', ${FONT_FALLBACK}`,
  fontFamilyMonospace: `'Rahdar Mono', 'Rahdar Mono Fallback', ${MONO_FALLBACK}`,
  headings: {
    fontFamily: `'Rahdar Sans', 'Rahdar Sans Fallback', ${FONT_FALLBACK}`,
    fontWeight: '600',
    sizes: {
      h1: { fontSize: '1rem', lineHeight: '1.3' },
      h2: { fontSize: '0.875rem', lineHeight: '1.4' },
      h3: { fontSize: '0.875rem', lineHeight: '1.4' },
      h4: { fontSize: '0.875rem', lineHeight: '1.4' },
      h5: { fontSize: '0.8125rem', lineHeight: '1.4' },
      h6: { fontSize: '0.75rem', lineHeight: '1.4' },
    },
  },
  components: {
    // Mantine's close button is an icon with no name; every dialog and drawer gets the same one. Its
    // title is the dialog's heading, so it reads as one: the h3 size and the heading weight.
    //
    // Every timing below comes from `other.motion`, so the console moves at one pace; reduced motion
    // zeroes Mantine's own transitions (respectReducedMotion) and the CSS durations (theme.css).
    // A link is never carried by colour alone (WCAG 1.4.1): in the dark scheme the accent text is no
    // 3:1 away from the body text, so every anchor is underlined.
    Anchor: Anchor.extend({ defaultProps: { underline: 'always' } }),
    Modal: Modal.extend({
      defaultProps: {
        padding: 'var(--as-space-card)',
        closeButtonProps: { 'aria-label': 'Close' },
        transitionProps: {
          transition: { ...grow, common: { transformOrigin: 'center' } },
          duration: other.motion.base,
          exitDuration: other.motion.fast,
          timingFunction: EASE,
        },
        // The overlay would otherwise take the dialog's own transition and scale with it.
        overlayProps: {
          transitionProps: {
            transition: 'fade',
            duration: other.motion.base,
            exitDuration: other.motion.fast,
            timingFunction: EASE,
          },
        },
      },
      styles: { title: dialogTitle },
    }),
    // A drawer keeps the slide its position gives it, at the console's pace.
    Drawer: Drawer.extend({
      defaultProps: {
        padding: 'var(--as-space-card)',
        closeButtonProps: { 'aria-label': 'Close' },
        transitionProps: { duration: other.motion.slow, exitDuration: other.motion.base, timingFunction: EASE },
      },
      styles: { title: dialogTitle },
    }),
    Popover: Popover.extend({
      defaultProps: {
        transitionProps: {
          transition: grow,
          duration: other.motion.fast,
          exitDuration: DROPDOWN_EXIT_MS,
          timingFunction: EASE,
        },
        shadow: 'md',
        offset: 6,
      },
    }),
    Menu: Menu.extend({
      defaultProps: {
        transitionProps: {
          transition: grow,
          duration: other.motion.fast,
          exitDuration: DROPDOWN_EXIT_MS,
          timingFunction: EASE,
        },
        shadow: 'md',
        offset: 6,
        // Mantine's default adds an invisible role="presentation" focus target as the first child of
        // role="menu", which axe reports as aria-required-children. Focus lands on the first item instead.
        withInitialFocusPlaceholder: false,
      },
    }),
    // A tooltip waits for a pointer that has settled, so sweeping across a toolbar does not set off
    // a row of them.
    Tooltip: Tooltip.extend({
      defaultProps: {
        openDelay: 300,
        transitionProps: { transition: 'fade', duration: other.motion.fast, timingFunction: EASE },
      },
    }),
    Collapse: Collapse.extend({
      defaultProps: { transitionDuration: other.motion.base, transitionTimingFunction: EASE },
    }),
    Accordion: Accordion.extend({
      defaultProps: { transitionDuration: other.motion.base },
    }),
    // Progress is not one of the transitions respectReducedMotion reaches: its fill moves by a CSS
    // transition, so it takes the token duration, which reduced motion zeroes.
    Progress: Progress.extend({
      vars: () => ({ root: { '--progress-transition-duration': 'var(--as-duration-slow)' } }),
      styles: { section: { transitionTimingFunction: EASE } },
    }),
    // A toast's close button is nameless the same way.
    Notification: Notification.extend({
      defaultProps: { closeButtonProps: { 'aria-label': 'Close', size: 'sm' }, loaderProps: { size: ICON.lg } },
    }),
  },
  other,
});

/**
 * The numbers CSS and JavaScript both read, emitted once so they cannot drift: a row's height is the
 * one the virtualizer uses and the one the grid draws. Passed to `MantineProvider` as a prop, not as a
 * theme field.
 *
 * The scheme blocks set Mantine's surface variables from ink, and the four `--as-surface*` steps: the page, the
 * raised, sunken and overlay surfaces, so a Mantine component and a `--as-*` token agree on what a surface is.
 */
export const cssVariablesResolver: CSSVariablesResolver = (t) => {
  const { density, motion, z, layout } = t.other as typeof other;
  return {
    variables: {
      '--as-row-h-compact': `${density.compact.rowH / 16}rem`,
      '--as-row-h-comfortable': `${density.comfortable.rowH / 16}rem`,
      '--as-cell-pad-compact': `${density.compact.pad / 16}rem`,
      '--as-cell-pad-comfortable': `${density.comfortable.pad / 16}rem`,
      '--as-duration-fast': `${motion.fast}ms`,
      '--as-duration-base': `${motion.base}ms`,
      '--as-duration-slow': `${motion.slow}ms`,
      '--as-z-sticky': `${z.sticky}`,
      '--as-z-header': `${z.header}`,
      '--as-z-nav': `${z.nav}`,
      '--as-nav-w': `${layout.navW / 16}rem`,
      '--as-nav-rail-w': `${layout.navRailW / 16}rem`,
      '--as-font-size-xs': t.fontSizes.xs,
      '--as-font-size-sm': t.fontSizes.sm,
      '--as-font-size-md': t.fontSizes.md,
      '--as-font-size-lg': t.fontSizes.lg,
      '--as-font-size-xl': t.fontSizes.xl,
      '--as-font-weight-regular': t.fontWeights.regular,
      '--as-font-weight-medium': t.fontWeights.medium,
      '--as-font-weight-strong': t.fontWeights.strong,
      '--as-font-weight-display': t.fontWeights.display,
    },
    light: {
      '--mantine-color-body': PAGE_LIGHT,
      '--mantine-color-text': ink[9],
      '--mantine-color-dimmed': ink[6],
      '--mantine-color-default': RAISED_LIGHT,
      '--mantine-color-default-hover': ink[1],
      '--mantine-color-default-border': ink[3],
      '--mantine-color-default-color': ink[9],
      '--mantine-color-placeholder': ink[6],
      '--mantine-color-anchor': teal[8],
      '--mantine-color-error': signal[7],
      '--as-surface': PAGE_LIGHT,
      '--as-surface-raised': RAISED_LIGHT,
      '--as-surface-sunken': ink[1],
      '--as-surface-overlay': OVERLAY.light,
    },
    dark: {
      '--mantine-color-body': inkDark[7],
      '--mantine-color-text': inkDark[0],
      '--mantine-color-dimmed': inkDark[2],
      '--mantine-color-default': inkDark[6],
      '--mantine-color-default-hover': inkDark[5],
      '--mantine-color-default-border': inkDark[5],
      '--mantine-color-default-color': inkDark[0],
      '--mantine-color-placeholder': inkDark[2],
      '--mantine-color-anchor': teal[4],
      '--mantine-color-error': signal[4],
      '--as-surface': inkDark[7],
      '--as-surface-raised': inkDark[6],
      '--as-surface-sunken': inkDark[8],
      '--as-surface-overlay': OVERLAY.dark,
    },
  };
};
