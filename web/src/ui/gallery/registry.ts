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

/** One state per string: `id|Label`, with `|busy` after it for a state that shows a spinner on purpose. */
function states(...rows: readonly string[]): readonly GalleryState[] {
  return rows.map((row) => {
    const [id = '', label = '', busy] = row.split('|');
    return busy === 'busy' ? { id, label, busy: true } : { id, label };
  });
}

/** One token per string: `--as-name|What it is for`. */
function tokens(...rows: readonly string[]): readonly TokenEntry[] {
  return rows.map((row) => {
    const [name = '', use = ''] = row.split('|');
    return { name, use };
  });
}

export const GALLERY = [
  {
    id: 'tokens',
    title: 'Tokens',
    group: 'Foundations',
    source: 'ui',
    covers: [],
    rule: 'Every value comes from the theme: components reference a token and never carry a colour, length, weight or icon size of their own.',
    states: states(
      'colour-ramps|Colour ramps',
      'surfaces|Surfaces and text',
      'tones|Status tones',
      'type|Type scale and weights',
      'spacing|Spacing',
      'edges|Radius, borders and elevation',
      'icons|Icon sizes',
      'motion|Motion',
      'charts|Chart colours',
    ),
  },
  {
    id: 'buttons',
    title: 'Buttons',
    group: 'Controls',
    source: 'ui',
    covers: [],
    rule: 'One primary per view; the danger variant names a destructive action and is never the only mark of one, because the label says it.',
    states: states('variants|Variants', 'sizes|Sizes', 'disabled-and-loading|Disabled and loading|busy'),
  },
  {
    id: 'inputs',
    title: 'Inputs',
    group: 'Controls',
    source: 'ui',
    covers: [],
    rule: 'Every field has a visible label and a reserved message line, so an error never moves the form.',
    states: states('default|Default', 'with-error|With an error', 'disabled|Disabled', 'choices|Choice controls'),
  },
  {
    id: 'field-row',
    title: 'FieldRow',
    group: 'Controls',
    source: 'ui',
    covers: ['FieldRow'],
    rule: 'Fields that belong on one line keep their input boxes aligned whatever their labels or messages hold.',
    states: states('default|Default', 'with-error|With an error'),
  },
  {
    id: 'kind-field',
    title: 'KindField',
    group: 'Controls',
    source: 'ui',
    covers: ['KindField'],
    rule: 'A choice among a few kinds, with a visible label like every other field.',
    states: states('default|Default', 'disabled|Disabled'),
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
    states: states('default|Title and description', 'meta-and-actions|Meta and actions'),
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
    states: states('plain|Plain', 'card|Card', 'nested|Nested (h3)', 'with-actions|With actions'),
  },
  {
    id: 'toolbar',
    title: 'Toolbar',
    group: 'Page structure',
    source: 'ui',
    covers: ['Toolbar'],
    rule: 'The row of controls above a view, labelled; arrow navigation only for a row of several controls.',
    states: states('default|Default', 'arrow-navigation|Arrow navigation'),
  },
  {
    id: 'description-list',
    title: 'DescriptionList',
    group: 'Page structure',
    source: 'ui',
    covers: ['DescriptionList'],
    rule: 'Terms and values in a native description list, never a two-column key and value table.',
    states: states('default|Default', 'with-hint|With hints', 'two-columns|Two columns', 'one-line|One line'),
  },
  {
    id: 'list-rows',
    title: 'Rows and Row',
    group: 'Page structure',
    source: 'ui',
    covers: ['Rows', 'Row'],
    rule: 'A named list of things, each with its facts and its action at the inline end.',
    states: states('default|Default', 'bounded|Bounded'),
  },
  {
    id: 'stat',
    title: 'Stat',
    group: 'Data',
    source: 'ui',
    covers: ['Stat'],
    rule: 'A labelled figure; an absent number says Unavailable and why, and never reads as zero.',
    states: states(
      'default|Default',
      'with-unit|With a unit',
      'zero|A real zero',
      'unavailable|Unavailable',
      'loading|Loading|busy',
    ),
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
    states: states('exact|Exact', 'estimate|Estimate', 'unavailable|Unavailable'),
  },
  {
    id: 'redacted-value',
    title: 'Governed values',
    group: 'Data',
    source: 'ui',
    covers: ['RedactionMarks', 'GovernedValue', 'WithheldNotice'],
    rule: 'A masked, dropped or revealed value says so in words and an icon; the value never reaches an attribute.',
    states: states('masked|Masked', 'dropped|Dropped', 'shown|Shown by grant', 'withheld|Withheld'),
  },
  {
    id: 'data-table',
    title: 'DataTable',
    group: 'Data',
    source: 'ui',
    covers: ['DataTable'],
    rule: 'One table, as a grid or a static table, with its loading, empty, filtered-empty and error states in place of its rows.',
    states: states(
      'grid|Grid',
      'grid-loading|Grid, loading|busy',
      'grid-empty|Grid, empty',
      'grid-filtered-empty|Grid, filtered empty',
      'grid-error|Grid, error',
      'static|Static',
      'static-empty|Static, empty',
    ),
  },
  {
    id: 'pager',
    title: 'Pager',
    group: 'Data',
    source: 'ui',
    covers: ['Pager'],
    rule: 'Previous and Next over a server page, with the position stated even on a single page.',
    states: states('first-page|First page', 'middle-page|Middle page', 'single-page|Single page', 'empty|Empty'),
  },
  {
    id: 'node-outcome-summary',
    title: 'NodeOutcomeSummary',
    group: 'Data',
    source: 'ui',
    covers: ['NodeOutcomeSummary', 'OutcomeSummary'],
    rule: 'A cluster-wide result as one object: the verdict first, then every node in words.',
    states: states('preview|Preview', 'partial|Partially applied', 'failed|Failed'),
  },
  {
    id: 'code-editor',
    title: 'CodeEditor',
    group: 'Data',
    source: 'ui',
    covers: ['CodeEditor'],
    rule: 'A labelled editor with diagnostics read out; without onChange it is read-only.',
    states: states('yaml|YAML', 'json-diagnostics|JSON with diagnostics', 'read-only|Read-only'),
  },
  {
    id: 'diagram-view',
    title: 'DiagramView',
    group: 'Data',
    source: 'ui',
    covers: ['DiagramView'],
    rule: 'A diagram named for assistive technology, whose node states are said in words and colour.',
    states: states('default|Default', 'node-states|Node states', 'selected|Selected node'),
  },
  {
    id: 'empty-state',
    title: 'EmptyState',
    group: 'Feedback',
    source: 'ui',
    covers: ['EmptyState'],
    rule: 'Says what the resource is, why there are none and what to do next; never a bare "No data".',
    states: states('empty|Empty', 'filtered-empty|Filtered empty', 'unreachable|Unreachable nodes'),
  },
  {
    id: 'error-state',
    title: 'ErrorState',
    group: 'Feedback',
    source: 'ui',
    covers: ['ErrorState'],
    rule: 'Names the cause and the next step; announced as an alert; Retry only where trying again can help.',
    states: states('block|Block', 'inline|Inline', 'fields|Validation fields', 'no-retry|No retry'),
  },
  {
    id: 'loading-state',
    title: 'LoadingState',
    group: 'Feedback',
    source: 'ui',
    covers: ['LoadingState'],
    rule: 'Reserves the size of what will arrive and names what is loading; never a bare spinner.',
    states: states('block|Block|busy', 'inline|Inline|busy'),
  },
  {
    id: 'notice',
    title: 'Notice',
    group: 'Feedback',
    source: 'ui',
    covers: ['Notice'],
    rule: 'A fact to read before going on, titled in words; danger is an alert, every other tone a status.',
    states: states('neutral|Neutral', 'info|Info', 'warning|Warning', 'danger|Danger', 'with-action|With an action'),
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
    states: states('allowed|Allowed', 'blocked|Blocked', 'blocked-with-snippet|Blocked with a snippet'),
  },
  {
    id: 'capability-reason',
    title: 'CapabilityReason',
    group: 'Safety',
    source: 'ui',
    covers: ['CapabilityReason'],
    rule: 'The one rendering of why something is unavailable, and the change that enables it.',
    states: states('reason|Reason', 'with-snippet|With a configuration snippet', 'with-command|With a command'),
  },
  {
    id: 'action-menu-item',
    title: 'ActionMenuItem',
    group: 'Safety',
    source: 'ui',
    covers: ['ActionMenuItem'],
    rule: 'A blocked item is never removed or disabled: it says why and opens the full reason.',
    states: states('default|Default', 'blocked|Blocked', 'danger|Danger'),
  },
  {
    id: 'confirm-dialog',
    title: 'ConfirmDialog',
    group: 'Safety',
    source: 'ui',
    covers: ['ConfirmDialog', 'DialogActions'],
    rule: 'States the consequence first and names the action on its button.',
    states: states(
      'default|Default',
      'danger|Danger',
      'hold|Hold to confirm',
      'blocked|Blocked',
      'pending|Pending|busy',
      'result|With a result',
    ),
  },
  {
    id: 'hold-to-confirm',
    title: 'HoldToConfirm',
    group: 'Safety',
    source: 'ui',
    covers: ['HoldToConfirm'],
    rule: 'An irreversible action is confirmed by pressing and holding, so a stray click cannot do it.',
    states: states('danger|Danger', 'default|Default tone', 'loading|Loading|busy', 'disabled|Disabled'),
  },
  {
    id: 'nav-item',
    title: 'NavItem',
    group: 'Shell',
    source: 'shell',
    covers: [],
    rule: 'The one navigation row; a blocked row stays focusable and says why.',
    states: states(
      'default|Default',
      'current|Current',
      'with-leading|With an icon',
      'disabled|Disabled with a reason',
      'collapsed|Collapsed',
    ),
  },
  {
    id: 'nav-group',
    title: 'NavGroup',
    group: 'Shell',
    source: 'shell',
    covers: [],
    rule: 'A group of rows under a heading that is a label, not an HTML heading.',
    states: states('default|Default', 'collapsed|Collapsed'),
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
  surfaces: tokens(
    '--as-surface|The page.',
    '--as-surface-raised|Cards, tables and controls.',
    '--as-surface-sunken|Wells, code and the sunken side of a split.',
    '--as-surface-overlay|Menus, popovers and dialogs.',
    '--as-text|Body text.',
    '--as-text-dimmed|Secondary text.',
    '--as-link|Links.',
    '--as-border|Hairlines between and around surfaces.',
    '--as-border-strong|An edge that must be seen, such as an input.',
    '--as-accent|The accent as a mark: focus, selection, the active row.',
    '--as-accent-fill|The primary button fill.',
    '--as-accent-fill-hover|The primary button fill under the pointer.',
    '--as-selected|A selected row.',
    '--as-row-hover|A row under the pointer.',
  ),
  tones: tokens(
    '--as-ok|A healthy state; quiet, at text colour.',
    '--as-live|A live feed.',
    '--as-stale|Data that stopped updating.',
    '--as-offline|Something unreachable.',
    '--as-warning|A warning mark.',
    '--as-danger|A danger mark.',
    '--as-tone-info-fg|Info text.',
    '--as-tone-info-bg|Info background.',
    '--as-tone-info-border|Info edge.',
    '--as-tone-warning-fg|Warning text.',
    '--as-tone-warning-bg|Warning background.',
    '--as-tone-warning-border|Warning edge.',
    '--as-tone-danger-fg|Danger text.',
    '--as-tone-danger-bg|Danger background.',
    '--as-tone-danger-border|Danger edge.',
  ),
  type: tokens(
    '--as-font-size-xs|Captions, trails and badges.',
    '--as-font-size-sm|Dense body, table cells and labels.',
    '--as-font-size-md|Body.',
    '--as-font-size-lg|Lead text.',
    '--as-font-size-xl|Display figures.',
    '--as-font-weight-regular|Body.',
    '--as-font-weight-medium|Labels.',
    '--as-font-weight-strong|Headings and emphasis.',
    '--as-font-weight-display|Figures.',
    '--as-tracking-tight|Large headings.',
    '--as-tracking-label|Small caps-style labels.',
  ),
  spacing: tokens(
    '--mantine-spacing-xxs|Inside a control.',
    '--mantine-spacing-xs|Between an icon and its label.',
    '--mantine-spacing-sm|Between related controls.',
    '--mantine-spacing-md|Between a label and a field group.',
    '--mantine-spacing-lg|Between sections of a card.',
    '--mantine-spacing-xl|Between sections of a page.',
    '--mantine-spacing-xxl|Around a page.',
  ),
  edges: tokens(
    '--mantine-radius-xs|Marks and swatches.',
    '--as-radius-control|Buttons and inputs.',
    '--as-radius-surface|Cards and panels.',
    '--mantine-radius-lg|Large surfaces.',
    '--mantine-radius-xl|Pills.',
    '--as-border-w|Every hairline.',
    '--as-border-w-strong|A mark that must be seen.',
    '--as-elevation-1|A raised card.',
    '--as-elevation-2|A menu.',
    '--as-elevation-3|A dialog.',
    '--as-focus-ring|The outline of a focused control.',
    '--as-focus-offset|The gap between a control and its focus ring.',
  ),
  icons: tokens(
    '--as-icon-xs|Inside a badge or a dense cell.',
    '--as-icon-sm|Inside a small button.',
    '--as-icon-md|Beside text.',
    '--as-icon-lg|Alone in a control.',
  ),
  motion: tokens(
    '--as-duration-fast|Press feedback, a tooltip.',
    '--as-duration-base|A menu or dialog opening.',
    '--as-duration-slow|A drawer, a progress bar.',
    '--as-ease|The default curve.',
    '--as-ease-out|Entering and responding.',
    '--as-ease-in-out|Moving across the screen.',
  ),
  charts: tokens(
    '--as-chart-1|The first series.',
    '--as-chart-2|The second series.',
    '--as-chart-3|The third series.',
    '--as-chart-4|The fourth series.',
    '--as-chart-threshold|A threshold line.',
    '--as-chart-grid|Grid lines.',
    '--as-chart-axis|Axis text.',
    '--as-chart-seq-1|The darkest step of a sequence.',
    '--as-chart-seq-2|The middle step of a sequence.',
    '--as-chart-seq-3|The lightest step of a sequence.',
  ),
} as const satisfies Record<string, readonly TokenEntry[]>;
