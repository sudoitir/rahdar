import { Stack, Text } from '@mantine/core';

import { Snippet } from '../../ui/RemedyBlock.tsx';
import { Section } from '../../ui/Section.tsx';
import type { ConnectionCheck } from './api.ts';
import { capabilityName, SERVICE_CAPABILITIES } from './connectionCheck.ts';

type Finding = ConnectionCheck['access'][number];

/** How to get what is missing: the change in words, then the text to copy. */
function Remedy({ finding }: Readonly<{ finding: Finding }>) {
  const code = (finding.remedy?.snippet ?? finding.snippet ?? '').trimEnd();
  return (
    <>
      {finding.remedy?.text ? (
        <Text size="xs" c="dimmed">
          {finding.remedy.text}
        </Text>
      ) : null}
      {code ? <Snippet code={code} label={`How to get it: ${capabilityName(finding.capability)}`} /> : null}
    </>
  );
}

/**
 * What a checked connection will not be able to do: first the rights its account lacks, each with what grants it, then
 * what the cluster itself does not offer, then what only a first use settles.
 */
export function AccessReport({ access }: Readonly<{ access: ConnectionCheck['access'] }>) {
  // A feature the system cannot have is a fact about it, not something that is missing.
  const lacking = access.filter(
    (a) => a.status !== 'AVAILABLE' && a.applicable !== false && !SERVICE_CAPABILITIES.has(a.capability),
  );
  const refused = lacking.filter((a) => a.status === 'UNAVAILABLE' && a.cause === 'account');
  const absent = lacking.filter((a) => a.status === 'UNAVAILABLE' && a.cause !== 'account');
  const open = new Map<string, Finding[]>();
  for (const a of lacking.filter((f) => f.status === 'UNKNOWN')) {
    open.set(a.reason, [...(open.get(a.reason) ?? []), a]);
  }
  return (
    <>
      {refused.length > 0 ? (
        <Section title="What this account cannot do" headingLevel={3}>
          <Stack gap="sm" component="ul" m={0} pl="md">
            {refused.map((a) => (
              <li key={a.capability}>
                <Stack gap="xs">
                  <Text size="sm">{a.reason}</Text>
                  <Remedy finding={a} />
                </Stack>
              </li>
            ))}
          </Stack>
        </Section>
      ) : null}
      {absent.length > 0 ? (
        <Section title="What this cluster does not offer" headingLevel={3}>
          <Stack gap="sm" component="ul" m={0} pl="md">
            {absent.map((a) => (
              <li key={a.capability}>
                <Stack gap="xs">
                  <Text size="sm">
                    <strong>{capabilityName(a.capability)}</strong>
                    {a.reason ? `: ${a.reason}` : ''}
                  </Text>
                  <Remedy finding={a} />
                </Stack>
              </li>
            ))}
          </Stack>
        </Section>
      ) : null}
      {open.size > 0 ? (
        <Section title="Not known yet" headingLevel={3}>
          <Stack gap="xs" component="ul" m={0} pl="md">
            {[...open].map(([reason, findings]) => (
              <li key={reason}>
                <Text size="sm">
                  <strong>{findings.map((a) => capabilityName(a.capability)).join(', ')}</strong>
                  {reason ? `: ${reason}` : ''}
                </Text>
              </li>
            ))}
          </Stack>
        </Section>
      ) : null}
    </>
  );
}
