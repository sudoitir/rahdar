import { HoldToConfirm } from 'rahdar-web';

export const Danger = () => <HoldToConfirm label="Purge queue orders.created" onConfirm={() => {}} />;

export const Default = () => <HoldToConfirm tone="default" label="Apply to 2 nodes" onConfirm={() => {}} />;

export const Disabled = () => <HoldToConfirm label="Delete subscription ORDERS" onConfirm={() => {}} disabled />;
