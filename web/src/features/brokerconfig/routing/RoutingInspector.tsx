import { Button, Group, Stack, Text } from '@mantine/core';

import type { ConfigDeclarationView } from '../api.ts';
import { removeItem } from '../document.ts';
import { addressRows, asItems, bridgeRows, divertRows, type Row } from '../pretty.ts';
import { useSaveDocument } from '../useSaveDocument.ts';
import { PermissionGate } from '../../../ui/PermissionGate.tsx';
import { DescriptionList } from '../../../ui/DescriptionList.tsx';
import { StatusBadge } from '../../../ui/StatusBadge.tsx';
import type { GateVerdict } from '../../../ui/permissionGate.ts';
import { KIND_WORDS, STATE_WORDS, type RoutingKind, type RoutingNodeView } from './routingGraph.ts';

/** The kinds a declaration can drop, and the section each lives in. */
const REMOVABLE: Partial<Record<RoutingKind, 'diverts' | 'bridges'>> = { divert: 'diverts', bridge: 'bridges' };

/** What the declaration says about the selected element, or why there is nothing to say. */
function rowsFor(declaration: ConfigDeclarationView, node: RoutingNodeView): Row[] {
  const doc = declaration.document;
  switch (node.kind) {
    case 'address': {
      const a = doc.addresses.find((x) => x.name === node.name);
      return a ? addressRows(a) : [];
    }
    case 'queue': {
      const a = doc.addresses.find((x) => x.queues.some((q) => q.name === node.name));
      return a ? addressRows(a).filter((r) => r.key === `queue ${node.name}`) : [];
    }
    case 'divert': {
      const d = doc.diverts.find((x) => x.name === node.name);
      return d ? divertRows(d) : [];
    }
    case 'bridge': {
      const b = doc.bridges.find((x) => x.name === node.name);
      return b ? bridgeRows(b) : [];
    }
    default:
      return [];
  }
}

/** The inspector before anything is chosen: says how to choose. */
function NothingSelected() {
  return (
    <Stack gap="xs">
      <Text size="sm" fw="strong">
        Nothing selected
      </Text>
      <Text size="sm" c="dimmed">
        Choose an element on the canvas, or enter the graph and move with the arrow keys. Everything it shows is also on
        the Configuration screen's declaration sections, with the same editors.
      </Text>
    </Stack>
  );
}

/** Edit and remove, or why there is nothing here to edit. */
function InspectorActions({
  node,
  writeGate,
  onEdit,
  remove,
  removing,
}: Readonly<{
  node: RoutingNodeView;
  writeGate: GateVerdict;
  onEdit: (section: string, item: string) => void;
  remove: (() => void) | null;
  removing: boolean;
}>) {
  if (!node.edit) {
    return (
      <Text size="sm" c="dimmed">
        {node.kind === 'target'
          ? 'This is on another broker. Declare the bridge that reaches it, not the target itself.'
          : 'Rahdar does not declare this element, so there is nothing here to edit. Declare it to bring it under the declaration.'}
      </Text>
    );
  }
  return (
    <Group gap="xs">
      <PermissionGate verdict={writeGate} what={`editing ${node.kind} ${node.name}`}>
        <Button
          variant="default"
          size="xs"
          onClick={() => onEdit(node.edit!.section, node.edit!.item)}
          disabled={writeGate.kind === 'blocked'}
        >
          Edit {node.kind} {node.name}
        </Button>
      </PermissionGate>
      {remove ? (
        <PermissionGate verdict={writeGate} what={`removing ${node.kind} ${node.name}`}>
          <Button
            variant="subtle"
            size="xs"
            loading={removing}
            onClick={remove}
            disabled={writeGate.kind === 'blocked'}
          >
            Remove from declaration
          </Button>
        </PermissionGate>
      ) : null}
    </Group>
  );
}

/**
 * The selected element: what it is, what it connects, which of the declared and
 * observed states it is in, and the actions that change it. Its editor is the
 * same drawer the Configuration screen's declaration sections opens, so the two
 * presentations cannot drift apart (ADR-0090).
 */
export function RoutingInspector({
  declaration,
  node,
  writeGate,
  onEdit,
}: Readonly<{
  declaration: ConfigDeclarationView;
  node: RoutingNodeView | null;
  writeGate: GateVerdict;
  onEdit: (section: string, item: string) => void;
}>) {
  const { save, isPending } = useSaveDocument(declaration, () => {});

  if (!node) return <NothingSelected />;

  const rows = rowsFor(declaration, node);
  const stateText = node.fault ? `${STATE_WORDS[node.state]}; ${node.fault}` : STATE_WORDS[node.state];
  const attention = node.state === 'DECLARED_ONLY' || node.state === 'OBSERVED_ONLY' || node.fault !== null;
  const section = node.edit ? REMOVABLE[node.kind] : undefined;
  const remove = section
    ? () => save(removeItem(declaration.document, section, node.name), `Removed ${node.kind} ${node.name}`)
    : null;

  return (
    <Stack gap="sm">
      <Stack gap="xs">
        <Text size="sm" c="dimmed">
          {KIND_WORDS[node.kind]}
        </Text>
        <Text size="sm" fw="strong">
          {node.name}
        </Text>
        <Text size="sm" c="dimmed">
          {node.connects}.
        </Text>
        <div aria-live="polite">
          <StatusBadge tone={attention ? 'warning' : 'neutral'}>{stateText}</StatusBadge>
        </div>
        {node.state === 'OBSERVED_ONLY' ? (
          <Text size="sm" c="dimmed">
            That is a statement about this declaration, not about where the element came from. Artemis records nothing
            that would say.
          </Text>
        ) : null}
      </Stack>

      {rows.length > 0 ? <DescriptionList label={`${node.name} as declared`} items={asItems(rows)} /> : null}

      <InspectorActions node={node} writeGate={writeGate} onEdit={onEdit} remove={remove} removing={isPending} />
    </Stack>
  );
}
