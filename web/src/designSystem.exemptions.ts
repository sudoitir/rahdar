/**
 * What the design-system guard (designSystem.guard.test.ts, ADR-0249) lets stand. Each entry names a file, the
 * rule it breaks and why the value cannot be a token. An entry whose file no longer breaks its rule is stale,
 * and the guard fails on it, so this list only ever shrinks to what is true.
 */

/** The rules the guard checks; each one is a count in the guard's report. */
export const GUARD_RULES = [
  'css-colour-literal',
  'css-px-length',
  'css-font-size-literal',
  'css-font-weight-literal',
  'css-line-height-literal',
  'css-mantine-colour-var',
  'tsx-numeric-prop',
  'tsx-colour-name',
  'tsx-skeleton-loader',
  'tsx-coloured-alert',
] as const;

export type GuardRule = (typeof GUARD_RULES)[number];

export interface Exemption {
  /** The file, from the web project root: `src/ui/DiagramView.tsx`. */
  readonly path: string;
  readonly rule: GuardRule;
  /** Why the value cannot be a token. */
  readonly reason: string;
}

const CANVAS = 'xyflow and ELK take numbers in their own coordinate space, which no token expresses.';

export const EXEMPTIONS: readonly Exemption[] = [
  { path: 'src/features/flow/FlowCanvas.tsx', rule: 'tsx-numeric-prop', reason: CANVAS },
  { path: 'src/features/flow/FlowCanvas.module.css', rule: 'css-px-length', reason: CANVAS },
  { path: 'src/features/clusters/TopologyCanvas.tsx', rule: 'tsx-numeric-prop', reason: CANVAS },
  { path: 'src/features/clusters/TopologyCanvas.module.css', rule: 'css-px-length', reason: CANVAS },
  { path: 'src/features/brokerconfig/routing/RoutingCanvas.tsx', rule: 'tsx-numeric-prop', reason: CANVAS },
  { path: 'src/features/brokerconfig/routing/RoutingCanvas.module.css', rule: 'css-px-length', reason: CANVAS },
  { path: 'src/ui/DiagramView.tsx', rule: 'tsx-numeric-prop', reason: CANVAS },
  { path: 'src/ui/DiagramView.module.css', rule: 'css-px-length', reason: CANVAS },
];
