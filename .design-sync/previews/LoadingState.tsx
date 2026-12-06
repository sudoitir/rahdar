import { LoadingState } from 'rahdar-web';

export const Block = () => <LoadingState label="Loading subscriptions" blockSize="8rem" />;

export const Inline = () => (
  <p>
    Reading the backlog <LoadingState label="Loading backlog" variant="inline" />
  </p>
);
