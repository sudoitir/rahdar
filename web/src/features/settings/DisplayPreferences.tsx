import { Button, Select, Stack, Switch, Text } from '@mantine/core';

import { setShortcutsHelpOpen, useSingleKeyShortcuts } from '../../kernel/keyboard/shortcuts.ts';

import { absoluteLabel, useServerNow } from '../../kernel/time/time.ts';
import {
  AUTO,
  displayZone,
  localZone,
  setDisplayZone,
  useDisplayZone,
  zoneOptions,
} from '../../kernel/time/timezone.ts';
import classes from './Settings.module.css';

/** Where the zone in use comes from: this browser, UTC, or an explicit pin. */
function ZoneNote({ preference, resolved }: Readonly<{ preference: string; resolved: string }>) {
  if (preference === AUTO) {
    return (
      <Text size="xs" c="dimmed">
        Detected from this browser, currently <strong>{localZone()}</strong>, and it follows the machine if that
        changes. Choose a zone above to pin it instead &mdash; a pinned choice is kept and is never reset back to
        automatic.
      </Text>
    );
  }
  if (resolved === 'UTC') {
    return (
      <Text size="xs" c="dimmed">
        UTC, which is what Rahdar&rsquo;s container and the broker logs you are likely correlating against are in.
      </Text>
    );
  }
  return (
    <Text size="xs" c="dimmed">
      Pinned to <strong>{resolved}</strong>, so it stays put wherever this browser is. Every timestamp names its offset,
      so a screen can still be lined up against a UTC log.
    </Text>
  );
}

/**
 * The operator's own display preferences.
 *
 * Deliberately the one section on this screen that is *not* ADR-0047 plane A.
 * Everything else here is stored in Postgres, audited, gated on `settings:write`
 * and shared by every user; this is browser-local, personal, needs no permission
 * and is not worth an audit row. Presenting the two as one list would misrepresent
 * both — hence the separate section and the explicit sentence saying so.
 */
export function DisplayPreferences() {
  const preference = useDisplayZone();
  // A live preview needs a live clock, and it must be Rahdar's — previewing the
  // workstation's clock in a chosen zone would answer the wrong question, since
  // the whole point of `app/time.ts` is that the workstation's clock may be wrong.
  const now = useServerNow();

  const [shortcuts, setShortcuts] = useSingleKeyShortcuts();

  const resolved = displayZone();
  const groups = zoneOptions();

  return (
    <Stack gap="xs" className={classes.display}>
      <Select
        label="Timezone"
        description={
          'The zone every timestamp on every screen is written in. Display only — nothing ' +
          'Rahdar stores or sends to a broker changes, and no other operator’s screen is ' +
          'affected.'
        }
        data={groups}
        value={preference}
        onChange={(next) => next && setDisplayZone(next)}
        searchable
        nothingFoundMessage="No timezone matches that"
        allowDeselect={false}
        size="xs"
        comboboxProps={{ withinPortal: true }}
      />

      {/*
        The preview is the point of this control. An IANA name is not something an
        operator can check in their head; the wall clock it produces is. Ticking,
        so it reads as live rather than as a frozen example.
      */}
      <Text size="xs" c="dimmed">
        Right now this reads{' '}
        <Text span ff="monospace" fw="medium" c="var(--as-text)">
          {absoluteLabel(now)}
        </Text>
      </Text>

      <ZoneNote preference={preference} resolved={resolved} />

      <Switch
        mt="md"
        size="sm"
        checked={shortcuts}
        onChange={(e) => setShortcuts(e.currentTarget.checked)}
        label="Single-key shortcuts"
        description="g then a letter to go to a view, ? for the list of shortcuts, / to focus a filter. Turn them off if you use speech input, or if they get in your way. ⌘K and ⌘B stay on."
      />
      <div>
        <Button variant="default" size="xs" onClick={() => setShortcutsHelpOpen(true)}>
          See every keyboard shortcut
        </Button>
      </div>
    </Stack>
  );
}
