import { ErrorState } from 'rahdar-web';

export const Block = () => (
  <ErrorState error={new Error('Connection to broker-1 timed out after 10 s')} onRetry={() => {}} blockSize="10rem" />
);

export const Inline = () => <ErrorState variant="inline" error={new Error('Could not read the consumer list')} onRetry={() => {}} />;
