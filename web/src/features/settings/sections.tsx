import { Text } from '@mantine/core';

import { Section } from '../../ui/Section.tsx';
import { DisplayPreferences } from './DisplayPreferences.tsx';
import { SecuritySettings } from './SecuritySettings.tsx';
import { RahdarHealth } from './RahdarHealth.tsx';

/** Account section: the operator's own display preferences, apart from anything a cluster's settings share. */
export function DisplaySection() {
  return (
    <>
      <Text size="sm" c="dimmed">
        Yours alone, kept in this browser.
      </Text>
      <DisplayPreferences />
    </>
  );
}

/** Administration tab: where Rahdar's key-encryption key comes from, and rotating it. It is the installation's, not a cluster's. */
export function EncryptionKeysPanel() {
  return (
    <Section
      title="Encryption keys"
      description="Stored passwords and tokens are encrypted under a key from your provider."
    >
      <SecuritySettings />
    </Section>
  );
}

/** Administration tab: Rahdar's own health, so an operator can tell whether it is Rahdar or the broker that is behind. */
export function RahdarHealthPanel() {
  return (
    <Section
      title="Rahdar health"
      description="Jobs, broker calls, database connections and event streams, read every 5 seconds."
    >
      <RahdarHealth />
    </Section>
  );
}
