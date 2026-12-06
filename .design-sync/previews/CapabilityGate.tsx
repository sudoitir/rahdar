import { CapabilityGate, Button } from 'rahdar-web';

export const Blocked = () => (
  <CapabilityGate
    what="purging a queue"
    verdict={{ kind: 'blocked', reason: 'This connection cannot purge queues.', snippet: '<security-setting match="#"><permission type="manage" roles="rahdar"/></security-setting>' }}
  >
    <Button disabled>Purge queue</Button>
  </CapabilityGate>
);

export const Allowed = () => (
  <CapabilityGate what="purging a queue" verdict={{ kind: 'allowed', uncertain: false }}>
    <Button>Purge queue</Button>
  </CapabilityGate>
);
