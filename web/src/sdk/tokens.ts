/**
 * The public design tokens, by name (ADR-0252). Each value is a CSS custom property that Rahdar's theme defines per
 * colour scheme and density, so a plugin styles itself with `var(${tokens.surfaceRaised})` and follows the host's
 * scheme. The keys are typed: a misspelt key fails to compile, and `tokens.test.ts` fails when a name here is no
 * longer in `theme.css`, or a token the theme declares is neither listed here nor marked internal there.
 */
export const tokens = {
  // Surfaces and text
  surface: '--as-surface',
  surfaceRaised: '--as-surface-raised',
  surfaceSunken: '--as-surface-sunken',
  surfaceOverlay: '--as-surface-overlay',
  text: '--as-text',
  textDimmed: '--as-text-dimmed',
  link: '--as-link',
  // Edges and radius
  border: '--as-border',
  borderStrong: '--as-border-strong',
  borderW: '--as-border-w',
  borderWStrong: '--as-border-w-strong',
  radiusControl: '--as-radius-control',
  radiusSurface: '--as-radius-surface',
  elevation1: '--as-elevation-1',
  elevation2: '--as-elevation-2',
  elevation3: '--as-elevation-3',
  // Accent and selection
  accent: '--as-accent',
  accentFill: '--as-accent-fill',
  accentFillHover: '--as-accent-fill-hover',
  selected: '--as-selected',
  rowHover: '--as-row-hover',
  rowOpen: '--as-row-open',
  focusRing: '--as-focus-ring',
  focusOffset: '--as-focus-offset',
  // Status and tones
  ok: '--as-ok',
  warning: '--as-warning',
  danger: '--as-danger',
  live: '--as-live',
  stale: '--as-stale',
  offline: '--as-offline',
  toneInfoFg: '--as-tone-info-fg',
  toneInfoBg: '--as-tone-info-bg',
  toneInfoBorder: '--as-tone-info-border',
  toneWarningFg: '--as-tone-warning-fg',
  toneWarningBg: '--as-tone-warning-bg',
  toneWarningBorder: '--as-tone-warning-border',
  toneDangerFg: '--as-tone-danger-fg',
  toneDangerBg: '--as-tone-danger-bg',
  toneDangerBorder: '--as-tone-danger-border',
  // Type
  fontSizeXs: '--as-font-size-xs',
  fontSizeSm: '--as-font-size-sm',
  fontSizeMd: '--as-font-size-md',
  fontSizeLg: '--as-font-size-lg',
  fontSizeXl: '--as-font-size-xl',
  fontSizeFigure: '--as-font-size-figure',
  fontName: '--as-font-name',
  fontWeightRegular: '--as-font-weight-regular',
  fontWeightMedium: '--as-font-weight-medium',
  fontWeightStrong: '--as-font-weight-strong',
  fontWeightDisplay: '--as-font-weight-display',
  trackingTight: '--as-tracking-tight',
  trackingLabel: '--as-tracking-label',
  // Icons and motion
  iconXs: '--as-icon-xs',
  iconSm: '--as-icon-sm',
  iconMd: '--as-icon-md',
  iconLg: '--as-icon-lg',
  durationFast: '--as-duration-fast',
  durationBase: '--as-duration-base',
  durationSlow: '--as-duration-slow',
  ease: '--as-ease',
  easeOut: '--as-ease-out',
  easeInOut: '--as-ease-in-out',
  // Charts
  chart1: '--as-chart-1',
  chart2: '--as-chart-2',
  chart3: '--as-chart-3',
  chart4: '--as-chart-4',
  chartGrid: '--as-chart-grid',
  chartAxis: '--as-chart-axis',
  chartThreshold: '--as-chart-threshold',
  chartSeq1: '--as-chart-seq-1',
  chartSeq2: '--as-chart-seq-2',
  chartSeq3: '--as-chart-seq-3',
} as const;

export type TokenName = keyof typeof tokens;

/** The CSS reference for a token: `cssVar('surfaceRaised')` is `var(--as-surface-raised)`. */
export function cssVar(name: TokenName): string {
  return `var(${tokens[name]})`;
}
