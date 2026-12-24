/** What another feature may import from this one; everything else in the folder is internal (ADR-0074). */
export { usePermissionsCatalogue, useTeamRoles, useUsers } from './api.ts';
export { PermissionPicker } from './PermissionPicker.tsx';
export type { PermissionView } from './api.ts';
