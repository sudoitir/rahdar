import { Notice, Button } from 'rahdar-web';

export const Tones = () => (
  <div style={{ display: 'grid', gap: 12 }}>
    <Notice title="Rahdar needs a restart" tone="warning" action={<Button size="xs">Restart</Button>}>
      A setting you changed applies after the next start.
    </Notice>
    <Notice title="Purge failed on broker-2" tone="danger">
      The node refused the command. Nothing was removed there.
    </Notice>
    <Notice title="Backups run nightly" tone="info">The last one finished at 02:10.</Notice>
    <Notice title="Read-only" tone="neutral">Your role can view this cluster but not change it.</Notice>
  </div>
);
