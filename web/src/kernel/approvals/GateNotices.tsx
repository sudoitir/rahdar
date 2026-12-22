import { Notice } from '../../ui/Notice.tsx';
import { useGateStatus } from './api.ts';
import { ApproverQuorumNotice } from './ApproverQuorumNotice.tsx';

/** Shown while a live instance runs a release that does not know the policies: what it is asked to do is not held. */
export function UngatedInstancesNotice() {
  const status = useGateStatus().data;
  const count = status?.enforcing ? (status.ungatedReplicas ?? 0) : 0;
  if (count === 0) return null;
  const one = count === 1;
  return (
    <Notice tone="warning" title={`${count} ${one ? 'instance runs' : 'instances run'} changes without approval`}>
      {one ? 'It runs' : 'They run'} an older release, which ignores approval policies and cancels open requests.
      Upgrade or stop {one ? 'it' : 'them'}.
    </Notice>
  );
}

/** What is wrong with the gate itself, wherever approvals are set up or decided. Nothing while it works. */
export function GateNotices() {
  return (
    <>
      <ApproverQuorumNotice />
      <UngatedInstancesNotice />
    </>
  );
}
