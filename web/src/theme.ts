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

/**
 * Ink: a cool neutral of low chroma (ADR-0250). It feeds Mantine's `gray` (light scheme) and, as `dark`, the
 * dark scheme. Steps run lightest to darkest, so Mantine's conventions hold in both: ink-0 is the page,
 * ink-3 the hairline, ink-4 the strong edge (3:1 on every surface and row tint), ink-6 dimmed text, ink-9
 * the text; dark-0 is the text, dark-2 dimmed text, dark-3 the strong edge, dark-5 a hover and the hairline,
 * dark-6 a raised surface, dark-7 the body.
 */
const ink: MantineColorsTuple = [
  '#F8F9FB',
  '#EEF0F3',
  '#DFE3E8',
  '#C9CCD1',
  '#787D83',
  '#6C7076',
  '#575B60',
  '#3E4146',
  '#25282C',
  '#111417',
] as unknown as MantineColorsTuple;

const inkDark: MantineColorsTuple = [
  '#E7EAED',
  '#CBCFD4',
  '#A7ABB1',
  '#82878C',
  '#6A6F75',
  '#262B30',
  '#16191C',
  '#0F1215',
  '#0A0C10',
  '#06080A',
] as unknown as MantineColorsTuple;

/**
 * Iris: the one accent, an indigo-blue at OKLCH hue 262 and chroma 0.165 (ADR-0250). Step 6 is the fill in
 * both schemes (primaryShade below) and step 5 its hover: a lift in lightness, not a darkening. Both hold two
 * floors at once: 3:1 against the lightest dark surface they sit on (the overlay, WCAG 1.4.11) and 4.5:1
 * for the white label. That is a band of luminance between 0.144 and 0.179, and steps 5 and 6 are inside it
 * (theme.contrast.test.ts measures the band). Step 4 is the link and mark on the dark scheme, step 7 on the light.
 */
const iris: MantineColorsTuple = [
  '#F4F7FC',
  '#DFEAFE',
  '#C4D8FD',
  '#9FC1FF',
  '#77A4F6',
  '#3C71D5',
  '#376ACF',
  '#2855AD',
  '#1D438C',
  '#122D62',
] as unknown as MantineColorsTuple;

/**
 * Amber: degraded, lagging, at risk. Step 4 is the text and mark on the dark scheme, step 7 on the light.
 * Warning and danger are told apart by lightness as well as hue: amber is the lighter of the two.
 */
const amber: MantineColorsTuple = [
  '#FDF5EC',
  '#FCE8CF',
  '#FCD7AB',
  '#F9CB92',
  '#F7BF77',
  '#E09F45',
  '#AD720D',
  '#784E08',
  '#6B4300',
  '#482C00',
] as unknown as MantineColorsTuple;

/** Signal: failed, down, destructive. Step 4 is the text and mark on the dark scheme, step 7 on the light. */
const signal: MantineColorsTuple = [
  '#FFF4F3',
  '#FFE4E1',
  '#FDCDC9',
  '#FDB5AF',
  '#F87E77',
  '#E45D58',
  '#BE222A',
  '#7C000F',
  '#72020E',
  '#530309',
] as unknown as MantineColorsTuple;

/** Lagoon: information, and the strings of code. Step 3 on the dark scheme, step 7 on the light. */
const lagoon: MantineColorsTuple = [
  '#EEF9FB',
  '#D2EEF1',
  '#B2E2E7',
  '#83D4DD',
  '#57C3CF',
  '#2CB2BF',
  '#158A95',
  '#045F68',
  '#095258',
  '#05373C',
] as unknown as MantineColorsTuple;

/**
 * Orchid: the second chart series, the sequential chart ramp and the numbers of code. It is a magenta, not a
 * violet, so a bar of data is never taken for the accent (OKLab distance, theme.contrast.test.ts).
 */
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

/** The two surfaces that are not on a ramp: a menu or dialog is the lightest surface of the dark scheme. */
const OVERLAY = { light: '#FFFFFF', dark: '#1D2125' };
const RAISED_LIGHT = '#FBFCFD';
const PAGE_LIGHT = '#F5F7F9';

const other = {
  density: {
    compact: { rowH: 28, pad: 8 },
    comfortable: { rowH: 36, pad: 12 },
  },
  motion: { fast: 120, base: 180, slow: 240 },
  z: { sticky: 2, header: 10, nav: 20 },
  layout: { navW: 264, navRailW: 64 },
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
 * A filled control in the accent lifts on hover (iris-5, lighter than the fill) where Mantine would darken it:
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
  const accent = input.color === undefined || input.color === 'iris' || input.color === 'blue';
  if (input.variant === 'filled' && accent) return { ...resolved, hover: 'var(--mantine-color-iris-5)' };
  return resolved;
};

export const theme = createTheme({
  primaryColor: 'iris',
  variantColorResolver,
  // One fill shade in both schemes: Mantine resolves `autoContrast` once, from the light shade, into an
  // inline label colour, so a fill that changed shade with the scheme would keep the other scheme's label.
  // Iris-6 carries a white label at 4.9:1 and stands at 3.2:1 against the overlay dark surface; its hover,
  // iris-5, lifts it and keeps both floors (theme.contrast.test.ts measures the band).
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
    iris,
    amber,
    signal,
    lagoon,
    orchid,
    // Mantine's own names for the same three tones, so a control that still asks for "red" gets signal.
    blue: iris,
    yellow: amber,
    red: signal,
  },
  defaultRadius: 'sm',
  radius: { xs: '0.125rem', sm: '0.25rem', md: '0.375rem', lg: '0.5rem', xl: '0.75rem' },
  spacing: { xxs: '0.125rem', xs: '0.25rem', sm: '0.5rem', md: '0.75rem', lg: '1rem', xl: '1.5rem', xxl: '2rem' },
  // Weight is a token: the hierarchy comes from the weight axis of the one typeface (ADR-0250).
  fontWeights: { regular: '400', medium: '500', bold: '700', strong: '600', display: '700' },
  fontSizes: { xs: '0.75rem', sm: '0.8125rem', md: '0.875rem', lg: '1rem', xl: '1.25rem' },
  lineHeights: { xs: '1.35', sm: '1.4', md: '1.45', lg: '1.5', xl: '1.4' },
  shadows: {
    xs: '0 1px 2px rgba(10, 12, 16, 0.08)',
    sm: '0 1px 3px rgba(10, 12, 16, 0.12), 0 1px 2px rgba(10, 12, 16, 0.08)',
    md: '0 4px 12px rgba(10, 12, 16, 0.16), 0 1px 3px rgba(10, 12, 16, 0.1)',
    lg: '0 12px 28px rgba(10, 12, 16, 0.2), 0 2px 6px rgba(10, 12, 16, 0.12)',
    xl: '0 20px 44px rgba(10, 12, 16, 0.28), 0 4px 10px rgba(10, 12, 16, 0.14)',
  },
  // Every Mantine transition — the console's disclosure included — is disabled when
  // the operating system says to reduce motion. Doing it here rather than per
  // component means a new component honours it by default rather than by review.
  respectReducedMotion: true,
  // The two typefaces are bundled (main.tsx); the fallback faces in theme.css carry the metrics of the
  // real ones, so the swap does not move the layout.
  fontFamily: `'Atkinson Hyperlegible Next Variable', 'Atkinson Hyperlegible Next Fallback', ${FONT_FALLBACK}`,
  fontFamilyMonospace: `'Atkinson Hyperlegible Mono Variable', 'Atkinson Hyperlegible Mono Fallback', ${MONO_FALLBACK}`,
  headings: {
    fontFamily: `'Atkinson Hyperlegible Next Variable', 'Atkinson Hyperlegible Next Fallback', ${FONT_FALLBACK}`,
    fontWeight: '600',
    sizes: {
      h1: { fontSize: '1.375rem', lineHeight: '1.3' },
      h2: { fontSize: '1.125rem', lineHeight: '1.35' },
      h3: { fontSize: '1rem', lineHeight: '1.4' },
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
      defaultProps: { closeButtonProps: { 'aria-label': 'Close' } },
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
      '--mantine-color-anchor': iris[7],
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
      '--mantine-color-anchor': iris[4],
      '--mantine-color-error': signal[4],
      '--as-surface': inkDark[7],
      '--as-surface-raised': inkDark[6],
      '--as-surface-sunken': inkDark[8],
      '--as-surface-overlay': OVERLAY.dark,
    },
  };
};
