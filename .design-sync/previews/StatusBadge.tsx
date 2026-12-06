import { StatusBadge } from 'rahdar-web';

export const Tones = () => (
  <div style={{ display: 'flex', gap: 8 }}>
    <StatusBadge tone="neutral">Live</StatusBadge>
    <StatusBadge tone="info">Syncing</StatusBadge>
    <StatusBadge tone="warning">Lagging</StatusBadge>
    <StatusBadge tone="danger">Split brain</StatusBadge>
  </div>
);
