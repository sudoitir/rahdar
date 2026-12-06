import { CapabilityReason } from 'rahdar-web';

export const WithSnippet = () => (
  <CapabilityReason
    size="sm"
    reason="This connection's role lacks the manage permission on orders.#, so Rahdar cannot purge these queues."
    snippet={'<security-setting match="orders.#">\n  <permission type="manage" roles="rahdar"/>\n</security-setting>'}
  />
);
