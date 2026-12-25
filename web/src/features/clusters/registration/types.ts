import type { ReactNode, SubmitEvent } from 'react';

import type { ConnectionCheck, RegisterClusterRequest } from '../api.ts';
import type { RegisterSearch } from './draft.ts';

export type IdentityPath = 'name' | 'description' | 'environmentId';

/** The fields every system's form ends with: what names the cluster. */
export interface IdentityValues {
  name: string;
  description: string;
  environmentId: string;
}

export const IDENTITY_EMPTY: IdentityValues = { name: '', description: '', environmentId: '' };

/** The check as the form stands: what it found, and whether it passed for exactly these inputs. */
export interface CheckContext {
  check: ConnectionCheck | null;
  passed: boolean;
}

/**
 * What the one registration flow needs of a system: its endpoints section, what its values are called and checked
 * as, and the request they make. Each system supplies one through a hook (`systems.ts`), because its values live in
 * a form of their own shape.
 */
export interface RegistrationDriver {
  /** The system's endpoints, credentials and TLS fields. */
  endpoints: ReactNode;
  /** What the cluster is named when the operator leaves it empty. */
  nameHint: string;
  /** What this system calls a member of the cluster, for the check's words. */
  nodeWord: 'node' | 'broker';
  identityInput: (path: IdentityPath) => object;
  /** Whether every field is acceptable as it stands; the form can be sent only then. */
  valid: boolean;
  /** Everything the check's verdict depends on, secrets included: one edited afterwards is a new check. */
  signature: string;
  request: (context: CheckContext) => RegisterClusterRequest;
  /** The submit handler: runs `run` when the values are valid, and otherwise shows every message and focuses the first. */
  onSubmit: (run: () => void) => (event?: SubmitEvent<HTMLFormElement>) => void;
  /** A check was started: whatever the last one left in the form is stale. */
  onChecking: () => void;
  /** What the system adds under the check, such as what registering can adopt. */
  afterCheck: (context: CheckContext) => ReactNode;
  /**
   * Puts the server's refusal of one field on that field. False when the form does not show the field, so the
   * refusal is shown as an error instead.
   */
  setFieldError: (field: string, message: string) => boolean;
}

/**
 * A system's registration hook. `check` is the last check's result, for what the form does once it has one, and
 * `prepared` is what the page's address fills in.
 */
export type UseRegistration = (check: ConnectionCheck | null, prepared: RegisterSearch) => RegistrationDriver;
