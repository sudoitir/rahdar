/**
 * The four icon sizes, in px (ADR-0249). Pass one as a tabler icon's `size`; `--as-icon-xs` to `--as-icon-lg`
 * in theme.css are the same sizes for CSS, and theme.contrast.test.ts checks the two agree.
 */
export const ICON = { xs: 12, sm: 14, md: 16, lg: 18 } as const;

export type IconSize = keyof typeof ICON;
