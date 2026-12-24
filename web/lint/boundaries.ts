/**
 * Module boundaries (ADR-0074): who may import whom, as data. oxlint.config.ts enforces them through
 * eslint-plugin-boundaries, and scripts/lint.test.ts proves that each policy refuses what it is for.
 */

/**
 * The features that may import another one, through its `index.ts` only; every feature may use clusters, the
 * platform they all work on.
 */
export const FEATURE_EDGES: Readonly<Record<string, readonly string[]>> = {
  activemq: ['messages'],
  apitokens: ['security'],
  audit: ['auditfeed', 'security'],
  auditexport: ['auditfeed'],
  auditfeed: ['security'],
  brokerconfig: ['messages'],
  lifecycle: ['auditfeed'],
  messages: ['resources', 'sql'],
  requests: ['security'],
  resources: ['sql'],
  rr: ['resources', 'sql'],
  sql: ['messages', 'resources'],
  transfer: ['resources'],
};

export const boundarySettings = {
  'boundaries/elements': [
    { type: 'kernel', pattern: 'src/kernel' },
    { type: 'ui', pattern: 'src/ui' },
    { type: 'app', pattern: 'src/app' },
    // The plugin SDK (ADR-0100): a curated re-export of kernel and ui for plugin bundles.
    { type: 'sdk', pattern: 'src/sdk' },
    { type: 'test', pattern: 'src/test' },
    { type: 'feature', pattern: 'src/features/*', capture: ['id'] },
  ],
  'boundaries/files': [
    { pattern: 'src/features/*/index.ts', category: 'entry' },
    { pattern: 'src/{kernel,ui,features}/**/*.test.{ts,tsx}', category: 'test-file' },
    // Fixtures are test data: they may use the test helpers, and only tests import them.
    { pattern: 'src/features/*/fixtures.ts', category: 'test-file' },
    { pattern: 'src/kernel/api/schema.d.ts', category: 'schema' },
    // The product's name, its theme and its entry point: they belong to no module and every module may read them.
    { pattern: 'src/*.{ts,tsx,css}', category: 'root' },
  ],
};

export const boundaryPolicies = [
  { from: { element: { type: '*' } }, allow: { to: { file: { categories: 'root' } } } },
  {
    from: { file: { categories: 'root' } },
    allow: { to: [{ file: { categories: 'root' } }, { element: { type: '*' } }] },
  },
  // A test beside its code uses the shared harness; every other edge it takes is held to its element's own policy.
  { from: { file: { categories: 'test-file' } }, allow: { to: { element: { type: 'test' } } } },
  // Shared components name the generated DTOs they render, and nothing else of the app.
  {
    from: { element: { type: 'ui' } },
    allow: {
      to: [{ element: { type: 'ui' } }, { element: { type: 'kernel' }, file: { categories: 'schema' } }],
    },
  },
  { from: { element: { type: 'kernel' } }, allow: { to: { element: { type: ['kernel', 'ui'] } } } },
  { from: { element: { type: 'sdk' } }, allow: { to: { element: { type: ['kernel', 'ui'] } } } },
  { from: { element: { type: ['app', 'test'] } }, allow: { to: { element: { type: '*' } } } },
  {
    from: { element: { type: 'feature' } },
    allow: {
      to: [
        { element: { type: ['kernel', 'ui'] } },
        { element: { type: 'feature', captured: { id: '{{ from.element.captured.id }}' } } },
        { element: { type: 'feature', captured: { id: 'clusters' } }, file: { categories: 'entry' } },
      ],
    },
  },
  ...Object.entries(FEATURE_EDGES).map(([from, to]) => ({
    from: { element: { type: 'feature', captured: { id: from } } },
    allow: { to: { element: { type: 'feature', captured: { id: to } }, file: { categories: 'entry' } } },
  })),
];
