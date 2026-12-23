import type { ListGap } from '../kernel/api/paging.ts';

/** What a RabbitMQ list answers when the cluster's account may not enter these virtual hosts. */
export function hiddenHosts(...hosts: string[]): ListGap {
  const count = hosts.length === 1 ? '1 virtual host is' : `${hosts.length} virtual hosts are`;
  return {
    certain: true,
    reason: `${count} hidden from this account: ${hosts.join(', ')}`,
    grant: 'Any permission on the virtual host.',
    snippet: hosts.map((host) => `rabbitmqctl set_permissions -p '${host}' <account> '^$' '^$' '^$'`).join('\n'),
  };
}
