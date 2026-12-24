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

type StateIdOf<Row extends string> = Row extends `${infer Id}|${string}` ? Id : never;

/** One state per string: `id|Label`, with `|busy` after it for a state that shows a spinner on purpose. */
function states<const Rows extends readonly string[]>(
  ...rows: Rows
): readonly { readonly id: StateIdOf<Rows[number]>; readonly label: string; readonly busy?: true }[] {
  return rows.map((row) => {
    const [id = '', label = '', busy] = row.split('|');
    return (busy === 'busy' ? { id, label, busy: true } : { id, label }) as {
      id: StateIdOf<Rows[number]>;
      label: string;
      busy?: true;
    };
  });
}

/** One token per string: `--as-name|What it is for`. */
function tokens(...rows: readonly string[]): readonly TokenEntry[] {
  return rows.map((row) => {
    const [name = '', use = ''] = row.split('|');
    return { name, use };
  });
}

/** An entry of the list, with its ids kept as literals so a demo without a state does not compile. */
function part<
  const Id extends string,
  const Group extends GalleryGroup,
  const Source extends GalleryPart['source'],
  const Covers extends readonly string[],
  const States extends readonly GalleryState[],
>(id: Id, title: string, group: Group, source: Source, covers: Covers, rule: string, partStates: States) {
  return { id, title, group, source, covers, rule, states: partStates };
}

export const GALLERY = [
  part(
    'tokens',
    'Tokens',
    'Foundations',
    'ui',
    [],
    'Every value comes from the theme: components reference a token and never carry a colour, length, weight or icon size of their own.',
    states(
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
  ),
  part(
    'buttons',
    'Buttons',
    'Controls',
    'ui',
    [],
    'One primary per view; the danger variant names a destructive action and is never the only mark of one, because the label says it.',
    states('variants|Variants', 'sizes|Sizes', 'disabled-and-loading|Disabled and loading|busy'),
  ),
  part(
    'inputs',
    'Inputs',
    'Controls',
    'ui',
    [],
    'Every field has a visible label and a reserved message line, so an error never moves the form.',
    states('default|Default', 'with-error|With an error', 'disabled|Disabled', 'choices|Choice controls'),
  ),
  part(
    'field-row',
    'FieldRow',
    'Controls',
    'ui',
    ['FieldRow'],
    'Fields that belong on one line keep their input boxes aligned whatever their labels or messages hold.',
    states('default|Default', 'with-error|With an error'),
  ),
  part(
    'kind-field',
    'KindField',
    'Controls',
    'ui',
    ['KindField'],
    'A choice among a few kinds, with a visible label like every other field.',
    states('default|Default', 'disabled|Disabled'),
  ),
  part(
    'choice-cards',
    'ChoiceCards',
    'Controls',
    'ui',
    ['ChoiceCards'],
    'A choice among things that differ in kind, each with its mark and what tells it from the others.',
    states('default|Default'),
  ),
  part(
    'with-side',
    'WithSide, FieldGroups and FormFoot',
    'Page structure',
    'ui',
    ['WithSide', 'FieldGroups', 'FormFoot'],
    'A main column and a panel that stays in view, together as wide as the page; the buttons of a form never leave it.',
    states('default|Default', 'refused|Refused'),
  ),
  part(
    'page',
    'Page',
    'Page structure',
    'ui',
    ['Page'],
    'The frame of a page: its parts in one column, on the one rhythm of space.',
    states('default|Default'),
  ),
  part(
    'page-header',
    'PageHeader',
    'Page structure',
    'ui',
    ['PageHeader'],
    'The page has exactly one h1, with its meta, description and actions around it.',
    states('default|Title and description', 'meta-and-actions|Meta and actions'),
  ),
  part(
    'page-header-breadcrumb',
    'PageHeader with breadcrumb',
    'Page structure',
    'shell',
    [],
    'The shell draws the cluster before the h1, on its line, as the way back to it.',
    states('default|Default'),
  ),
  part(
    'split',
    'Split and DetailHead',
    'Page structure',
    'ui',
    ['Split', 'DetailHead'],
    'A list and what its open row holds, side by side, each scrolling on its own; a narrow window shows a pane the reader opened over the list.',
    states('closed|Closed', 'open|Open'),
  ),
  part(
    'section',
    'Section',
    'Page structure',
    'ui',
    ['Section'],
    'A titled region named by its heading; h2 by default, h3 inside another section.',
    states('plain|Plain', 'card|Card', 'nested|Nested (h3)', 'with-actions|With actions'),
  ),
  part(
    'toolbar',
    'Toolbar',
    'Page structure',
    'ui',
    ['Toolbar'],
    'The row of controls above a view, labelled: filters at the start, the action last. A table under it adds its count and Columns to the row.',
    states('default|Default', 'arrow-navigation|Arrow navigation', 'over-a-table|Over a table'),
  ),
  part(
    'tabs-row',
    'TabsRow',
    'Page structure',
    'ui',
    ['TabsRow'],
    "A page's tabs, with the count and Columns of the table under them at the end of the same row.",
    states('over-a-table|Over a table'),
  ),
  part(
    'description-list',
    'DescriptionList',
    'Page structure',
    'ui',
    ['DescriptionList'],
    'Terms and values in a native description list, never a two-column key and value table.',
    states('default|Default', 'with-hint|With hints', 'two-columns|Two columns', 'one-line|One line', 'across|Across'),
  ),
  part(
    'list-rows',
    'Rows and Row',
    'Page structure',
    'ui',
    ['Rows', 'Row'],
    'A named list of things, each with its facts and its action at the inline end.',
    states('default|Default', 'bounded|Bounded'),
  ),
  part(
    'stat',
    'Stat',
    'Data',
    'ui',
    ['Stat'],
    'A labelled figure; an absent number says Unavailable and why, and never reads as zero.',
    states(
      'default|Default',
      'with-unit|With a unit',
      'zero|A real zero',
      'unavailable|Unavailable',
      'loading|Loading|busy',
    ),
  ),
  part(
    'status-badge',
    'StatusBadge',
    'Data',
    'ui',
    ['StatusBadge'],
    'A state in words; the tone only emphasises it, and quiet states stay quiet.',
    states('tones|Tones'),
  ),
  part(
    'lane',
    'Lane',
    'Data',
    'ui',
    ['Lane', 'WideLane', 'LaneAxis'],
    'What arrives, waits and leaves, on one scale of powers of ten: an amount is as long in every lane, colour is only for what is wrong, and the reading is in words.',
    states(
      'quiet|Working',
      'trouble|Growing, and with nobody to consume',
      'paused|Paused',
      'unknown|Empty and not reported',
      'wide|Wide, with a part and its scale',
    ),
  ),
  part(
    'node-glyph',
    'NodeGlyph',
    'Data',
    'ui',
    ['NodeGlyph'],
    'A node as one tile: full while it serves, an outline while it stands by, crossed out when it does not answer, with its words beside it.',
    states('states|Every state'),
  ),
  part(
    'health-summary',
    'HealthSummary',
    'Data',
    'ui',
    ['HealthSummary'],
    'A verdict in words with the facts it rests on, the reasons and at most one action; a fault gets a rule, a healthy view none.',
    states(
      'healthy|Healthy',
      'degraded|Degraded',
      'unreachable|Unreachable',
      'stale|Stale figures',
      'loading|Loading|busy',
    ),
  ),
  part(
    'attention-list',
    'AttentionList',
    'Data',
    'ui',
    ['AttentionList'],
    'What needs the operator, most severe first; an empty list says nothing needs attention only when every source answered.',
    states(
      'rows|Rows',
      'more|More than shown',
      'empty-complete|Empty, complete',
      'empty-incomplete|Empty, incomplete',
      'loading|Loading|busy',
    ),
  ),
  part(
    'figure-band',
    'FigureBand',
    'Data',
    'ui',
    ['FigureBand'],
    'Key figures in tiles of one height; a figure that is not known says Not reported, Withheld or Unavailable with its reason, and never reads as zero.',
    states(
      'exact|Exact and at least',
      'absent|Not reported, withheld, unavailable',
      'trend|With a trend',
      'tones|Warning and danger',
      'links|Linked labels',
      'loading|Loading|busy',
    ),
  ),
  part(
    'sparkline',
    'Sparkline',
    'Data',
    'ui',
    ['Sparkline'],
    'A trend in the neutral stroke with no fill or animation; a missing sample is a gap, and the reading is in words.',
    states('default|Default', 'gaps|With gaps', 'too-few|Too few samples'),
  ),
  part(
    'time-chart',
    'TimeChart',
    'Data',
    'shell',
    [],
    'One measure over time: each line is named at its end, a stretch with no samples says so, and the pointer or the arrow keys read a moment.',
    states(
      'default|Default',
      'trouble|In and out, with where trouble began',
      'several|Several equals, with limits; a legend names them',
      'bare|Only the line, beside a figure',
      'none|No samples',
    ),
  ),
  part(
    'activity-list',
    'ActivityList',
    'Data',
    'ui',
    ['ActivityList'],
    'Recent events, newest first; a failure or a partly done change takes a badge, a success only the word.',
    states('default|Default', 'empty|Empty', 'notes|With notes', 'loading|Loading|busy'),
  ),
  part(
    'overview-skeleton',
    'OverviewSkeleton',
    'Data',
    'ui',
    ['OverviewSkeleton'],
    'Every region of the Overview at its final size while it loads, so nothing shifts when the figures arrive.',
    states('default|Default|busy'),
  ),
  part(
    'backlog-cell',
    'BacklogCell',
    'Data',
    'ui',
    ['BacklogCell'],
    'A backlog figure says whether it is exact, an estimate or unavailable, and never shows an unknown as 0.',
    states('exact|Exact', 'estimate|Estimate', 'unavailable|Unavailable'),
  ),
  part(
    'redacted-value',
    'Governed values',
    'Data',
    'ui',
    ['RedactionMarks', 'GovernedValue', 'WithheldNotice'],
    'A masked, dropped or revealed value says so in words and an icon; the value never reaches an attribute.',
    states('masked|Masked', 'dropped|Dropped', 'shown|Shown by grant', 'withheld|Withheld'),
  ),
  part(
    'data-table',
    'DataTable',
    'Data',
    'ui',
    ['DataTable'],
    'One table, as a grid or a static table, with its loading, empty, filtered-empty and error states in place of its rows.',
    states(
      'grid|Grid',
      'grid-loading|Grid, loading|busy',
      'grid-empty|Grid, empty',
      'grid-filtered-empty|Grid, filtered empty',
      'grid-error|Grid, error',
      'static|Static',
      'static-empty|Static, empty',
    ),
  ),
  part(
    'pager',
    'Pager',
    'Data',
    'ui',
    ['Pager'],
    'Previous and Next over a server page, with the position stated even on a single page.',
    states('first-page|First page', 'middle-page|Middle page', 'single-page|Single page', 'empty|Empty'),
  ),
  part(
    'node-outcome-summary',
    'NodeOutcomeSummary',
    'Data',
    'ui',
    ['NodeOutcomeSummary', 'OutcomeSummary'],
    'A cluster-wide result as one object: the verdict first, then every node in words.',
    states('preview|Preview', 'partial|Partially applied', 'failed|Failed'),
  ),
  part(
    'code-editor',
    'CodeEditor',
    'Data',
    'ui',
    ['CodeEditor'],
    'A labelled editor with diagnostics read out; without onChange it is read-only.',
    states('yaml|YAML', 'json-diagnostics|JSON with diagnostics', 'read-only|Read-only'),
  ),
  part(
    'diagram-view',
    'DiagramView',
    'Data',
    'ui',
    ['DiagramView'],
    'A diagram named for assistive technology, whose node states are said in words and colour.',
    states('default|Default', 'node-states|Node states', 'selected|Selected node'),
  ),
  part(
    'state-glyph',
    'StateGlyph',
    'Data',
    'ui',
    ['StateGlyph'],
    'A node state as a shape, never a colour alone: each of the seven states has its own glyph, and its words are always beside it.',
    states('kinds|Every state', 'scales|Sizes'),
  ),
  part(
    'tone-glyph',
    'ToneGlyph',
    'Data',
    'ui',
    ['ToneGlyph'],
    'A group or link tone as a shape with its words beside it: healthy, degraded, critical and not fully read differ in form.',
    states('tones|Every tone'),
  ),
  part(
    'load-bar',
    'LoadBar',
    'Data',
    'ui',
    ['LoadBar'],
    'One load figure as a labelled number and a bar; a figure not reported says so and is never zero, and one past its limit shows a full bar and says it is over.',
    states(
      'reported|Reported',
      'not-reported|Not reported',
      'over-limit|Over its limit',
      'at-least|At least',
      'floor|Below its minimum',
      'cell|In a cell',
    ),
  ),
  part(
    'tile',
    'Tile',
    'Data',
    'ui',
    ['Tile'],
    'One node as a button of a fixed size per tier, so a refresh moves nothing: its state in words and a glyph, its name and one load figure.',
    states('full|Full', 'compact|Compact', 'cell|Cells', 'states|Every state', 'chosen|Chosen'),
  ),
  part(
    'group-header',
    'GroupHeader',
    'Data',
    'ui',
    ['GroupHeader'],
    'A group says its health in a glyph and words, its aggregate by state and its own words, and its button says whether it is open and how many nodes it holds.',
    states('open|Open', 'collapsed|Collapsed', 'tones|Every tone'),
  ),
  part(
    'link-entry',
    'LinkEntry',
    'Data',
    'ui',
    ['LinkEntry'],
    'A link in one vocabulary for every system: its tone as a shape, who it joins and which way, its words, its count and whether it is broken.',
    states('tones|Every tone', 'broken|Broken', 'counted|Directed, with a count'),
  ),
  part(
    'empty-state',
    'EmptyState',
    'Feedback',
    'ui',
    ['EmptyState'],
    'Says what the resource is, why there are none and what to do next; never a bare "No data".',
    states('empty|Empty', 'filtered-empty|Filtered empty', 'unreachable|Unreachable nodes'),
  ),
  part(
    'toast',
    'Toast',
    'Feedback',
    'ui',
    ['Mark', 'ToastLine'],
    'Raised through notify. The toast of a running action becomes its outcome where it stands; a failure stays until dismissed.',
    states('running|Running|busy', 'done|Done', 'undo|Undo', 'failed|Failed', 'partial|Partial', 'notice|Notice'),
  ),
  part(
    'error-state',
    'ErrorState',
    'Feedback',
    'ui',
    ['ErrorState'],
    'Names the cause and the next step; announced as an alert; Retry only where trying again can help.',
    states('block|Block', 'inline|Inline', 'fields|Validation fields', 'no-retry|No retry'),
  ),
  part(
    'loading-state',
    'LoadingState',
    'Feedback',
    'ui',
    ['LoadingState'],
    'Reserves the size of what will arrive and names what is loading; never a bare spinner.',
    states('block|Block|busy', 'inline|Inline|busy'),
  ),
  part(
    'notice',
    'Notice',
    'Feedback',
    'ui',
    ['Notice'],
    'A fact to read before going on, titled in words; danger is an alert, every other tone a status.',
    states('neutral|Neutral', 'info|Info', 'warning|Warning', 'danger|Danger', 'with-action|With an action'),
  ),
  part(
    'list-gap-notice',
    'ListGapNotice',
    'Feedback',
    'ui',
    ['ListGapNotice'],
    'Why a list may be short and what to grant: a quiet line when rows may be missing, a warning when they are.',
    states('info|May be short', 'grant|What to grant', 'warning|Known to be short', 'many|Many nodes'),
  ),
  part(
    'identity-basis-note',
    'IdentityBasisNote',
    'Feedback',
    'ui',
    ['IdentityBasisNote'],
    'Tells a confirmation that a recreated resource cannot be told apart.',
    states('configuration|Configuration basis'),
  ),
  part(
    'replica-lag-notice',
    'ReplicaLagNotice',
    'Feedback',
    'ui',
    ['ReplicaLagNotice'],
    'Says a history may lag the primary when it was read from a replica.',
    states('lagging|Lagging'),
  ),
  part(
    'held-request-link',
    'HeldRequestLink',
    'Feedback',
    'ui',
    ['HeldRequestLink'],
    'The link from a held outcome to its request page.',
    states('default|Default'),
  ),
  part(
    'permission-gate',
    'PermissionGate',
    'Safety',
    'ui',
    ['PermissionGate'],
    'A control the operator may not use stays visible and explains itself in place.',
    states('allowed|Allowed', 'blocked|Blocked'),
  ),
  part(
    'remedy-block',
    'RemedyBlock',
    'Safety',
    'ui',
    ['RemedyBlock', 'Snippet'],
    "How to turn a feature the cluster cannot do on: a release, a setting to copy, a broker plugin, the account's rights.",
    states(
      'version|A release to upgrade to',
      'snippet|A configuration snippet',
      'redacted|Withheld',
      'none|Nothing to do',
    ),
  ),
  part(
    'action-menu-item',
    'ActionMenuItem',
    'Safety',
    'ui',
    ['ActionMenuItem'],
    'A blocked item is never removed or disabled: it says why and opens the full reason.',
    states('default|Default', 'blocked|Blocked', 'danger|Danger'),
  ),
  part(
    'confirm-dialog',
    'ConfirmDialog',
    'Safety',
    'ui',
    ['ConfirmDialog', 'DialogActions'],
    'States the consequence first and names the action on its button.',
    states(
      'default|Default',
      'danger|Danger',
      'hold|Hold to confirm',
      'blocked|Blocked',
      'pending|Pending|busy',
      'result|With a result',
    ),
  ),
  part(
    'hold-to-confirm',
    'HoldToConfirm',
    'Safety',
    'ui',
    ['HoldToConfirm'],
    'An irreversible action is confirmed by pressing and holding, so a stray click cannot do it.',
    states('danger|Danger', 'default|Default tone', 'loading|Loading|busy', 'disabled|Disabled'),
  ),
  part(
    'nav-item',
    'NavItem',
    'Shell',
    'shell',
    [],
    'The one navigation row; a blocked row stays focusable and says why.',
    states(
      'default|Default',
      'current|Current',
      'with-leading|With an icon',
      'disabled|Disabled with a reason',
      'collapsed|Collapsed',
    ),
  ),
  part(
    'nav-group',
    'NavGroup',
    'Shell',
    'shell',
    [],
    'A group of rows under a heading that is a label, not an HTML heading.',
    states('default|Default', 'collapsed|Collapsed', 'sidebar|In the sidebar'),
  ),
  part(
    'freshness-mark',
    'Freshness mark',
    'Shell',
    'shell',
    [],
    'A dot and one word in the header, silent when current; the age of the data is in a tooltip, never ticking text.',
    states('live|Live', 'polling|Polling', 'reconnecting|Reconnecting', 'offline|Offline', 'paused|Paused'),
  ),
  part(
    'freshness-banner',
    'Freshness banner',
    'Shell',
    'shell',
    [],
    'Under the header, in words, only when the page is not current: Offline, Reconnecting after three seconds, or Paused.',
    states('offline|Offline', 'reconnecting|Reconnecting', 'paused|Paused'),
  ),
  part(
    'public-layout',
    'Public layout',
    'Shell',
    'shell',
    [],
    'Every signed-out screen: the product, one title, a card that grows downward and never shrinks between steps.',
    states('sign-in|Sign in', 'second-factor|Second factor, step 2 of 2', 'wide|Enrolment, wide'),
  ),
  part(
    'section-nav',
    'SectionNav',
    'Shell',
    'shell',
    [],
    "A page's sections as links, the open one beside the list and in the address.",
    states('default|Default'),
  ),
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
  OverviewAnchor: 'The link of the Overview parts (health action, attention, figures, activity), shown through them.',
  Placeholder: 'The loading form of the Overview parts, shown by OverviewSkeleton and their loading states.',
  TableControlsHost:
    'Where a title, a heading or a toolbar takes the controls of the table under it; shown by toolbar/over-a-table.',
  Measurer: 'Measures column widths off screen; draws nothing.',
  SectionDescription: 'The line under a heading, drawn by Section for its description; shown by section/plain.',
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
export const COLOUR_RAMPS = ['teal', 'gray', 'dark', 'petrol', 'amber', 'signal', 'orchid'] as const;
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
    '--as-row-open|The row open in a pane beside its list.',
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
    '--as-font-size-figure|The one number a page leads with.',
    '--as-font-name|The name of a resource, with a zero that is never read as an O.',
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
    '--mantine-spacing-sm|Between the parts of one thing.',
    '--mantine-spacing-md|Between the lines of a group.',
    '--mantine-spacing-lg|Between blocks of one group.',
    '--mantine-spacing-xl|Between columns.',
    '--mantine-spacing-xxl|Around a page.',
    '--as-space-page-top|From the application header to the title.',
    '--as-space-title|From the title to the first content.',
    '--as-space-group|Between a group and the next.',
    '--as-space-heading|From a heading to what it heads.',
    '--as-space-controls|From a row of controls to what it controls.',
    '--as-space-control|Between controls beside each other.',
    '--as-space-label|Between a label and its field.',
    '--as-space-card|Inside a card, on every side.',
    '--as-space-page-end|Under the last of the page.',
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
