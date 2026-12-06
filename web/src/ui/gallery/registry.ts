/**
 * Every shared part the design-system page shows, and the states each can reach (ADR-0249). This is data and
 * nothing else, so the page, its tests and the screenshot sweep (`scripts/sweep/designSystem.ts`, which runs in
 * Node) all read one list: it imports nothing. The elements live in `demos.tsx` (parts that need only `ui/`)
 * and `kernel/shell/DesignSystemViewParts.tsx` (the shell's own parts), typed against this list, so a state
 * without a demo does not compile. `designSystem.test.ts` fails when a shared component has no entry here.
 */

export interface GalleryState {
  /** The `?state=` value: lower-case words joined by hyphens. */
  readonly id: string;
  readonly label: string;
  /**
   * The state shows a spinner, a skeleton or an `aria-busy` control on purpose, so the sweep does not wait for the
   * page to stop reporting that it is busy; it still checks the capture for axe, overflow and layout shift.
   */
  readonly busy?: true;
}

export interface GalleryPart {
  /** The `?part=` value. */
  readonly id: string;
  readonly title: string;
  readonly group: GalleryGroup;
  /** `ui` parts are demonstrated from `ui/gallery`; `shell` parts need the shell's own components. */
  readonly source: 'ui' | 'shell';
  /** The component exports of `ui/` and the SDK this entry shows. */
  readonly covers: readonly string[];
  /** The rule the part carries, in a sentence. */
  readonly rule: string;
  readonly states: readonly GalleryState[];
}

export const GALLERY_GROUPS = [
  'Foundations',
  'Controls',
  'Page structure',
  'Data',
  'Feedback',
  'Safety',
  'Shell',
] as const;
export type GalleryGroup = (typeof GALLERY_GROUPS)[number];

export const GALLERY = [
  {
    id: 'tokens',
    title: 'Tokens',
    group: 'Foundations',
    source: 'ui',
    covers: [],
    rule: 'Every value comes from the theme: components reference a token and never carry a colour, length, weight or icon size of their own.',
    states: [
      { id: 'colour-ramps', label: 'Colour ramps' },
      { id: 'surfaces', label: 'Surfaces and text' },
      { id: 'tones', label: 'Status tones' },
      { id: 'type', label: 'Type scale and weights' },
      { id: 'spacing', label: 'Spacing' },
      { id: 'edges', label: 'Radius, borders and elevation' },
      { id: 'icons', label: 'Icon sizes' },
      { id: 'motion', label: 'Motion' },
      { id: 'charts', label: 'Chart colours' },
    ],
  },
  {
    id: 'buttons',
    title: 'Buttons',
    group: 'Controls',
    source: 'ui',
    covers: [],
    rule: 'One primary per view; the danger variant names a destructive action and is never the only mark of one, because the label says it.',
    states: [
      { id: 'variants', label: 'Variants' },
      { id: 'sizes', label: 'Sizes' },
      { id: 'disabled-and-loading', label: 'Disabled and loading', busy: true },
    ],
  },
  {
    id: 'inputs',
    title: 'Inputs',
    group: 'Controls',
    source: 'ui',
    covers: [],
    rule: 'Every field has a visible label and a reserved message line, so an error never moves the form.',
    states: [
      { id: 'default', label: 'Default' },
      { id: 'with-error', label: 'With an error' },
      { id: 'disabled', label: 'Disabled' },
      { id: 'choices', label: 'Choice controls' },
    ],
  },
  {
    id: 'field-row',
    title: 'FieldRow',
    group: 'Controls',
    source: 'ui',
    covers: ['FieldRow'],
    rule: 'Fields that belong on one line keep their input boxes aligned whatever their labels or messages hold.',
    states: [
      { id: 'default', label: 'Default' },
      { id: 'with-error', label: 'With an error' },
    ],
  },
  {
    id: 'kind-field',
    title: 'KindField',
    group: 'Controls',
    source: 'ui',
    covers: ['KindField'],
    rule: 'A choice among a few kinds, with a visible label like every other field.',
    states: [
      { id: 'default', label: 'Default' },
      { id: 'disabled', label: 'Disabled' },
    ],
  },
  {
    id: 'page',
    title: 'Page',
    group: 'Page structure',
    source: 'ui',
    covers: ['Page'],
    rule: 'The frame of a page: its parts in one column, spaced by the spacing scale.',
    states: [{ id: 'default', label: 'Default' }],
  },
  {
    id: 'page-header',
    title: 'PageHeader',
    group: 'Page structure',
    source: 'ui',
    covers: ['PageHeader'],
    rule: 'The page has exactly one h1, with its meta, description and actions around it.',
    states: [
      { id: 'default', label: 'Title and description' },
      { id: 'meta-and-actions', label: 'Meta and actions' },
    ],
  },
  {
    id: 'page-header-breadcrumb',
    title: 'PageHeader with breadcrumb',
    group: 'Page structure',
    source: 'shell',
    covers: [],
    rule: 'The shell draws the trail above the h1; the last crumb is the current page.',
    states: [{ id: 'default', label: 'Default' }],
  },
  {
    id: 'section',
    title: 'Section',
    group: 'Page structure',
    source: 'ui',
    covers: ['Section'],
    rule: 'A titled region named by its heading; h2 by default, h3 inside another section.',
    states: [
      { id: 'plain', label: 'Plain' },
      { id: 'card', label: 'Card' },
      { id: 'nested', label: 'Nested (h3)' },
      { id: 'with-actions', label: 'With actions' },
    ],
  },
  {
    id: 'toolbar',
    title: 'Toolbar',
    group: 'Page structure',
    source: 'ui',
    covers: ['Toolbar'],
    rule: 'The row of controls above a view, labelled; arrow navigation only for a row of several controls.',
    states: [
      { id: 'default', label: 'Default' },
      { id: 'arrow-navigation', label: 'Arrow navigation' },
    ],
  },
  {
    id: 'description-list',
    title: 'DescriptionList',
    group: 'Page structure',
    source: 'ui',
    covers: ['DescriptionList'],
    rule: 'Terms and values in a native description list, never a two-column key and value table.',
    states: [
      { id: 'default', label: 'Default' },
      { id: 'with-hint', label: 'With hints' },
      { id: 'two-columns', label: 'Two columns' },
      { id: 'one-line', label: 'One line' },
    ],
  },
  {
    id: 'list-rows',
    title: 'Rows and Row',
    group: 'Page structure',
    source: 'ui',
    covers: ['Rows', 'Row'],
    rule: 'A named list of things, each with its facts and its action at the inline end.',
    states: [
      { id: 'default', label: 'Default' },
      { id: 'bounded', label: 'Bounded' },
    ],
  },
  {
    id: 'stat',
    title: 'Stat',
    group: 'Data',
    source: 'ui',
    covers: ['Stat'],
    rule: 'A labelled figure; an absent number says Unavailable and why, and never reads as zero.',
    states: [
      { id: 'default', label: 'Default' },
      { id: 'with-unit', label: 'With a unit' },
      { id: 'zero', label: 'A real zero' },
      { id: 'unavailable', label: 'Unavailable' },
      { id: 'loading', label: 'Loading', busy: true },
    ],
  },
  {
    id: 'status-badge',
    title: 'StatusBadge',
    group: 'Data',
    source: 'ui',
    covers: ['StatusBadge'],
    rule: 'A state in words; the tone only emphasises it, and quiet states stay quiet.',
    states: [{ id: 'tones', label: 'Tones' }],
  },
  {
    id: 'backlog-cell',
    title: 'BacklogCell',
    group: 'Data',
    source: 'ui',
    covers: ['BacklogCell'],
    rule: 'A backlog figure says whether it is exact, an estimate or unavailable, and never shows an unknown as 0.',
    states: [
      { id: 'exact', label: 'Exact' },
      { id: 'estimate', label: 'Estimate' },
      { id: 'unavailable', label: 'Unavailable' },
    ],
  },
  {
    id: 'redacted-value',
    title: 'Governed values',
    group: 'Data',
    source: 'ui',
    covers: ['RedactionMarks', 'GovernedValue', 'WithheldNotice'],
    rule: 'A masked, dropped or revealed value says so in words and an icon; the value never reaches an attribute.',
    states: [
      { id: 'masked', label: 'Masked' },
      { id: 'dropped', label: 'Dropped' },
      { id: 'shown', label: 'Shown by grant' },
      { id: 'withheld', label: 'Withheld' },
    ],
  },
  {
    id: 'data-table',
    title: 'DataTable',
    group: 'Data',
    source: 'ui',
    covers: ['DataTable'],
    rule: 'One table, as a grid or a static table, with its loading, empty, filtered-empty and error states in place of its rows.',
    states: [
      { id: 'grid', label: 'Grid' },
      { id: 'grid-loading', label: 'Grid, loading', busy: true },
      { id: 'grid-empty', label: 'Grid, empty' },
      { id: 'grid-filtered-empty', label: 'Grid, filtered empty' },
      { id: 'grid-error', label: 'Grid, error' },
      { id: 'static', label: 'Static' },
      { id: 'static-empty', label: 'Static, empty' },
    ],
  },
  {
    id: 'pager',
    title: 'Pager',
    group: 'Data',
    source: 'ui',
    covers: ['Pager'],
    rule: 'Previous and Next over a server page, with the position stated even on a single page.',
    states: [
      { id: 'first-page', label: 'First page' },
      { id: 'middle-page', label: 'Middle page' },
      { id: 'single-page', label: 'Single page' },
      { id: 'empty', label: 'Empty' },
    ],
  },
  {
    id: 'node-outcome-summary',
    title: 'NodeOutcomeSummary',
    group: 'Data',
    source: 'ui',
    covers: ['NodeOutcomeSummary', 'OutcomeSummary'],
    rule: 'A cluster-wide result as one object: the verdict first, then every node in words.',
    states: [
      { id: 'preview', label: 'Preview' },
      { id: 'partial', label: 'Partially applied' },
      { id: 'failed', label: 'Failed' },
    ],
  },
  {
    id: 'code-editor',
    title: 'CodeEditor',
    group: 'Data',
    source: 'ui',
    covers: ['CodeEditor'],
    rule: 'A labelled editor with diagnostics read out; without onChange it is read-only.',
    states: [
      { id: 'yaml', label: 'YAML' },
      { id: 'json-diagnostics', label: 'JSON with diagnostics' },
      { id: 'read-only', label: 'Read-only' },
    ],
  },
  {
    id: 'diagram-view',
    title: 'DiagramView',
    group: 'Data',
    source: 'ui',
    covers: ['DiagramView'],
    rule: 'A diagram named for assistive technology, whose node states are said in words and colour.',
    states: [
      { id: 'default', label: 'Default' },
      { id: 'node-states', label: 'Node states' },
      { id: 'selected', label: 'Selected node' },
    ],
  },
  {
    id: 'empty-state',
    title: 'EmptyState',
    group: 'Feedback',
    source: 'ui',
    covers: ['EmptyState'],
    rule: 'Says what the resource is, why there are none and what to do next; never a bare "No data".',
    states: [
      { id: 'empty', label: 'Empty' },
      { id: 'filtered-empty', label: 'Filtered empty' },
      { id: 'unreachable', label: 'Unreachable nodes' },
    ],
  },
  {
    id: 'error-state',
    title: 'ErrorState',
    group: 'Feedback',
    source: 'ui',
    covers: ['ErrorState'],
    rule: 'Names the cause and the next step; announced as an alert; Retry only where trying again can help.',
    states: [
      { id: 'block', label: 'Block' },
      { id: 'inline', label: 'Inline' },
      { id: 'fields', label: 'Validation fields' },
      { id: 'no-retry', label: 'No retry' },
    ],
  },
  {
    id: 'loading-state',
    title: 'LoadingState',
    group: 'Feedback',
    source: 'ui',
    covers: ['LoadingState'],
    rule: 'Reserves the size of what will arrive and names what is loading; never a bare spinner.',
    states: [
      { id: 'block', label: 'Block', busy: true },
      { id: 'inline', label: 'Inline', busy: true },
    ],
  },
  {
    id: 'notice',
    title: 'Notice',
    group: 'Feedback',
    source: 'ui',
    covers: ['Notice'],
    rule: 'A fact to read before going on, titled in words; danger is an alert, every other tone a status.',
    states: [
      { id: 'neutral', label: 'Neutral' },
      { id: 'info', label: 'Info' },
      { id: 'warning', label: 'Warning' },
      { id: 'danger', label: 'Danger' },
      { id: 'with-action', label: 'With an action' },
    ],
  },
  {
    id: 'identity-basis-note',
    title: 'IdentityBasisNote',
    group: 'Feedback',
    source: 'ui',
    covers: ['IdentityBasisNote'],
    rule: 'Tells a confirmation that a recreated resource cannot be told apart.',
    states: [{ id: 'configuration', label: 'Configuration basis' }],
  },
  {
    id: 'replica-lag-notice',
    title: 'ReplicaLagNotice',
    group: 'Feedback',
    source: 'ui',
    covers: ['ReplicaLagNotice'],
    rule: 'Says a history may lag the primary when it was read from a replica.',
    states: [{ id: 'lagging', label: 'Lagging' }],
  },
  {
    id: 'held-request-link',
    title: 'HeldRequestLink',
    group: 'Feedback',
    source: 'ui',
    covers: ['HeldRequestLink'],
    rule: 'The link from a held outcome to its request page.',
    states: [{ id: 'default', label: 'Default' }],
  },
  {
    id: 'capability-gate',
    title: 'CapabilityGate',
    group: 'Safety',
    source: 'ui',
    covers: ['CapabilityGate'],
    rule: 'A control the connection cannot use stays visible and explains itself in place.',
    states: [
      { id: 'allowed', label: 'Allowed' },
      { id: 'blocked', label: 'Blocked' },
      { id: 'blocked-with-snippet', label: 'Blocked with a snippet' },
    ],
  },
  {
    id: 'capability-reason',
    title: 'CapabilityReason',
    group: 'Safety',
    source: 'ui',
    covers: ['CapabilityReason'],
    rule: 'The one rendering of why something is unavailable, and the change that enables it.',
    states: [
      { id: 'reason', label: 'Reason' },
      { id: 'with-snippet', label: 'With a configuration snippet' },
      { id: 'with-command', label: 'With a command' },
    ],
  },
  {
    id: 'action-menu-item',
    title: 'ActionMenuItem',
    group: 'Safety',
    source: 'ui',
    covers: ['ActionMenuItem'],
    rule: 'A blocked item is never removed or disabled: it says why and opens the full reason.',
    states: [
      { id: 'default', label: 'Default' },
      { id: 'blocked', label: 'Blocked' },
      { id: 'danger', label: 'Danger' },
    ],
  },
  {
    id: 'confirm-dialog',
    title: 'ConfirmDialog',
    group: 'Safety',
    source: 'ui',
    covers: ['ConfirmDialog', 'DialogActions'],
    rule: 'States the consequence first and names the action on its button.',
    states: [
      { id: 'default', label: 'Default' },
      { id: 'danger', label: 'Danger' },
      { id: 'hold', label: 'Hold to confirm' },
      { id: 'blocked', label: 'Blocked' },
      { id: 'pending', label: 'Pending', busy: true },
      { id: 'result', label: 'With a result' },
    ],
  },
  {
    id: 'hold-to-confirm',
    title: 'HoldToConfirm',
    group: 'Safety',
    source: 'ui',
    covers: ['HoldToConfirm'],
    rule: 'An irreversible action is confirmed by pressing and holding, so a stray click cannot do it.',
    states: [
      { id: 'danger', label: 'Danger' },
      { id: 'default', label: 'Default tone' },
      { id: 'loading', label: 'Loading', busy: true },
      { id: 'disabled', label: 'Disabled' },
    ],
  },
  {
    id: 'nav-item',
    title: 'NavItem',
    group: 'Shell',
    source: 'shell',
    covers: [],
    rule: 'The one navigation row; a blocked row stays focusable and says why.',
    states: [
      { id: 'default', label: 'Default' },
      { id: 'current', label: 'Current' },
      { id: 'with-leading', label: 'With an icon' },
      { id: 'disabled', label: 'Disabled with a reason' },
      { id: 'collapsed', label: 'Collapsed' },
    ],
  },
  {
    id: 'nav-group',
    title: 'NavGroup',
    group: 'Shell',
    source: 'shell',
    covers: [],
    rule: 'A group of rows under a heading that is a label, not an HTML heading.',
    states: [
      { id: 'default', label: 'Default' },
      { id: 'collapsed', label: 'Collapsed' },
    ],
  },
  {
    id: 'section-nav',
    title: 'SectionNav',
    group: 'Shell',
    source: 'shell',
    covers: [],
    rule: "A page's sections as links, the open one beside the list and in the address.",
    states: [{ id: 'default', label: 'Default' }],
  },
] as const satisfies readonly GalleryPart[];

export type GalleryEntry = (typeof GALLERY)[number];
export type PartId = GalleryEntry['id'];
export type StateOf<P extends PartId> = Extract<GalleryEntry, { id: P }>['states'][number]['id'];
export type PartIdFrom<S extends GalleryPart['source']> = Extract<GalleryEntry, { source: S }>['id'];

/** The entry for `id`, or undefined. */
export function findPart(id: unknown): GalleryPart | undefined {
  return GALLERY.find((part) => part.id === id);
}

/**
 * What `/design-system` keeps in its address. An unknown part leaves both out, so the page opens at the first; an
 * unknown state keeps the part and opens at its first state.
 */
export function parseGallerySearch(raw: Record<string, unknown>): { part?: string; state?: string } {
  const part = findPart(raw.part);
  if (!part) return {};
  const state = part.states.find((candidate) => candidate.id === raw.state);
  return state ? { part: part.id, state: state.id } : { part: part.id };
}

/**
 * Component exports of `ui/` and the SDK that show nothing of their own, with why. Every other component export
 * needs an entry in {@link GALLERY}, or the sweep and `designSystem.test.ts` fail and name it.
 */
export const NON_VISUAL: Readonly<Record<string, string>> = {
  GridTable: 'The grid renderer of DataTable, shown through it.',
  StaticTable: 'The static renderer of DataTable, shown through it.',
  HeaderCell: 'A header cell of DataTable, shown through it.',
  ColumnsMenu: 'The Columns control of DataTable, shown through it.',
  GridFind: 'The find bar of DataTable, shown through it.',
  SkeletonRows: 'The placeholder rows of DataTable, shown by its loading state.',
  SkeletonTableRows: 'The placeholder rows of DataTable, shown by its loading state.',
  LoadingLabel: 'The loading caption of DataTable, shown by its loading state.',
  RefetchBar: 'The refetch bar of DataTable, shown through it.',
  StateSlot: 'The slot under DataTable rows, shown by its empty and error states.',
  Measurer: 'Measures column widths off screen; draws nothing.',
  MiddleTruncate: 'A cell and DescriptionList one-line value, shown through them.',
  FocusableScroll: 'A scroll area that takes focus for a dialog or drawer, shown inside the dialogs.',
  AnchoredMenu: 'The one menu a grid opens at a row, shown through DataTable and ActionMenuItem.',
  ViewControls: 'The zoom and fit buttons of a React Flow canvas, shown through DiagramView.',
  MetricChart: 'Reads a cluster metric stream, which the page has no cluster to supply.',
  StepUpPrompt: 'Reads the signed-in session and renders only after a refused step-up.',
  ApiError: 'An error class, not a component.',
  OperationHeldError: 'An error class, not a component.',
};

/** One token a token section shows: the CSS custom property it reads, and what it is for. */
export interface TokenEntry {
  readonly name: string;
  readonly use: string;
}

/** The ramps of the palette, from step 0 to 9. `gray` is the ink ramp. */
export const COLOUR_RAMPS = ['iris', 'gray', 'dark', 'lagoon', 'amber', 'signal', 'orchid'] as const;
export const RAMP_STEPS = [0, 1, 2, 3, 4, 5, 6, 7, 8, 9] as const;

export const TOKEN_SECTIONS = {
  surfaces: [
    { name: '--as-surface', use: 'The page.' },
    { name: '--as-surface-raised', use: 'Cards, tables and controls.' },
    { name: '--as-surface-sunken', use: 'Wells, code and the sunken side of a split.' },
    { name: '--as-surface-overlay', use: 'Menus, popovers and dialogs.' },
    { name: '--as-text', use: 'Body text.' },
    { name: '--as-text-dimmed', use: 'Secondary text.' },
    { name: '--as-link', use: 'Links.' },
    { name: '--as-border', use: 'Hairlines between and around surfaces.' },
    { name: '--as-border-strong', use: 'An edge that must be seen, such as an input.' },
    { name: '--as-accent', use: 'The accent as a mark: focus, selection, the active row.' },
    { name: '--as-accent-fill', use: 'The primary button fill.' },
    { name: '--as-accent-fill-hover', use: 'The primary button fill under the pointer.' },
    { name: '--as-selected', use: 'A selected row.' },
    { name: '--as-row-hover', use: 'A row under the pointer.' },
  ],
  tones: [
    { name: '--as-ok', use: 'A healthy state; quiet, at text colour.' },
    { name: '--as-live', use: 'A live feed.' },
    { name: '--as-stale', use: 'Data that stopped updating.' },
    { name: '--as-offline', use: 'Something unreachable.' },
    { name: '--as-warning', use: 'A warning mark.' },
    { name: '--as-danger', use: 'A danger mark.' },
    { name: '--as-tone-info-fg', use: 'Info text.' },
    { name: '--as-tone-info-bg', use: 'Info background.' },
    { name: '--as-tone-info-border', use: 'Info edge.' },
    { name: '--as-tone-warning-fg', use: 'Warning text.' },
    { name: '--as-tone-warning-bg', use: 'Warning background.' },
    { name: '--as-tone-warning-border', use: 'Warning edge.' },
    { name: '--as-tone-danger-fg', use: 'Danger text.' },
    { name: '--as-tone-danger-bg', use: 'Danger background.' },
    { name: '--as-tone-danger-border', use: 'Danger edge.' },
  ],
  type: [
    { name: '--as-font-size-xs', use: 'Captions, trails and badges.' },
    { name: '--as-font-size-sm', use: 'Dense body, table cells and labels.' },
    { name: '--as-font-size-md', use: 'Body.' },
    { name: '--as-font-size-lg', use: 'Lead text.' },
    { name: '--as-font-size-xl', use: 'Display figures.' },
    { name: '--as-font-weight-regular', use: 'Body.' },
    { name: '--as-font-weight-medium', use: 'Labels.' },
    { name: '--as-font-weight-strong', use: 'Headings and emphasis.' },
    { name: '--as-font-weight-display', use: 'Figures.' },
    { name: '--as-tracking-tight', use: 'Large headings.' },
    { name: '--as-tracking-label', use: 'Small caps-style labels.' },
  ],
  spacing: [
    { name: '--mantine-spacing-xxs', use: 'Inside a control.' },
    { name: '--mantine-spacing-xs', use: 'Between an icon and its label.' },
    { name: '--mantine-spacing-sm', use: 'Between related controls.' },
    { name: '--mantine-spacing-md', use: 'Between a label and a field group.' },
    { name: '--mantine-spacing-lg', use: 'Between sections of a card.' },
    { name: '--mantine-spacing-xl', use: 'Between sections of a page.' },
    { name: '--mantine-spacing-xxl', use: 'Around a page.' },
  ],
  edges: [
    { name: '--mantine-radius-xs', use: 'Marks and swatches.' },
    { name: '--as-radius-control', use: 'Buttons and inputs.' },
    { name: '--as-radius-surface', use: 'Cards and panels.' },
    { name: '--mantine-radius-lg', use: 'Large surfaces.' },
    { name: '--mantine-radius-xl', use: 'Pills.' },
    { name: '--as-border-w', use: 'Every hairline.' },
    { name: '--as-border-w-strong', use: 'A mark that must be seen.' },
    { name: '--as-elevation-1', use: 'A raised card.' },
    { name: '--as-elevation-2', use: 'A menu.' },
    { name: '--as-elevation-3', use: 'A dialog.' },
    { name: '--as-focus-ring', use: 'The outline of a focused control.' },
    { name: '--as-focus-offset', use: 'The gap between a control and its focus ring.' },
  ],
  icons: [
    { name: '--as-icon-xs', use: 'Inside a badge or a dense cell.' },
    { name: '--as-icon-sm', use: 'Inside a small button.' },
    { name: '--as-icon-md', use: 'Beside text.' },
    { name: '--as-icon-lg', use: 'Alone in a control.' },
  ],
  motion: [
    { name: '--as-duration-fast', use: 'Press feedback, a tooltip.' },
    { name: '--as-duration-base', use: 'A menu or dialog opening.' },
    { name: '--as-duration-slow', use: 'A drawer, a progress bar.' },
    { name: '--as-ease', use: 'The default curve.' },
    { name: '--as-ease-out', use: 'Entering and responding.' },
    { name: '--as-ease-in-out', use: 'Moving across the screen.' },
  ],
  charts: [
    { name: '--as-chart-1', use: 'The first series.' },
    { name: '--as-chart-2', use: 'The second series.' },
    { name: '--as-chart-3', use: 'The third series.' },
    { name: '--as-chart-4', use: 'The fourth series.' },
    { name: '--as-chart-threshold', use: 'A threshold line.' },
    { name: '--as-chart-grid', use: 'Grid lines.' },
    { name: '--as-chart-axis', use: 'Axis text.' },
    { name: '--as-chart-seq-1', use: 'The darkest step of a sequence.' },
    { name: '--as-chart-seq-2', use: 'The middle step of a sequence.' },
    { name: '--as-chart-seq-3', use: 'The lightest step of a sequence.' },
  ],
} as const satisfies Record<string, readonly TokenEntry[]>;
