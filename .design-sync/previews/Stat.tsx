import { Stat } from 'rahdar-web';

export const Figures = () => (
  <div style={{ display: 'flex', gap: 32 }}>
    <Stat label="Throughput" value="1,842" unit="msg/s" />
    <Stat label="Consumers" value="96" />
    <Stat label="Oldest message" value={null} unavailableReason="The broker does not report message age." />
    <Stat label="Backlog" value={null} loading />
  </div>
);
