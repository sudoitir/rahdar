# Approval policies as a file

`GET /api/v1/approval-policies/export` writes this file and `POST /api/v1/approval-policies/import` reads it. Write it by hand
or with a script to bring policies from an approval plugin that cannot hand them over itself. Both need `approval:manage`.

```json
{
  "format": "approval-policies",
  "formatVersion": 1,
  "exportedAt": "2026-12-22T09:30:00Z",
  "managePermission": "acme-approvals:manage",
  "policies": [
    {
      "id": "0193f0a2-5c1e-7b3a-9d40-2f6b8c1e7a55",
      "versions": [
        {
          "version": 1,
          "deleted": false,
          "changedAt": "2026-03-01T08:00:00Z",
          "changedById": null,
          "changedBy": "erin",
          "policy": {
            "name": "Purges in production",
            "types": ["subscription.purge"],
            "traits": [],
            "environmentIds": [],
            "clusterIds": [],
            "minCount": 0,
            "ttlSeconds": 86400,
            "tolerancePct": 0,
            "mfaRequired": false
          }
        }
      ]
    }
  ],
  "notificationRoutes": [
    {
      "channelId": "0193f0a2-7d11-7c44-8a52-91b0c3d4e5f6",
      "events": ["REQUESTED", "EXPIRED", "FAILED"],
      "content": "SUMMARY",
      "environmentIds": [],
      "clusterIds": []
    }
  ]
}
```

| Field | Meaning |
| --- | --- |
| `formatVersion` | 1. A change that an earlier release could misread raises it, and an unknown one is refused |
| `exportedAt` | For people. An import does not read it |
| `managePermission` | Optional, from a plugin: its permission whose holders manage its policies. An export from here leaves it out |
| `policies[].id` | The id the policy keeps. Open requests and audit records name it |
| `versions[]` | Every version, in any order. The highest number is the policy. The earlier ones are its history |
| `deleted` | The version is the policy's deletion, and `policy` is what it said until then |
| `changedAt`, `changedBy` | When and by whom. Kept as they are |
| `changedById` | The id of that account, when this installation knows it |
| `policy` | What the version says, as in `POST /api/v1/approval-policies` |
| `notificationRoutes` | Which notification channels are told about requests. Left out, nothing is said about them |
| `channelId` | The id of the channel, from `GET /api/v1/channels`. A channel has one route |
| `events` | `REQUESTED`, `APPROVED`, `REJECTED`, `CANCELLED`, `EXPIRED`, `SUCCEEDED`, `FAILED`, `REFUSED`, `OUTCOME_UNKNOWN` |
| `content` | `SUMMARY` says what is asked, by whom and where. `MINIMAL`, also when left out, only that there is a request |
| `environmentIds`, `clusterIds` | Only about these. Empty means any. Both have to match when both are set |

## Importing

```json
{
  "file": { "format": "approval-policies", "formatVersion": 1, "policies": [] },
  "operationTypes": { "acme-approvals:policy.*": "approval-policy.*" },
  "managePermission": "acme-approvals:manage",
  "leaveOutInvalid": false
}
```

- **`?dryRun=true` says what would happen** to each policy and which roles would get a permission.
- **While a plugin decides, the policies wait** until it is disabled or uninstalled. Roles with the plugin's approver permission
  get `approval:decide`, and those with `managePermission` get `approval:manage`. That needs `user:admin` as well.
  `DELETE /api/v1/approval-policies/hand-over` forgets all of it, and needs `user:admin` when roles got something.
- **Without a plugin** it is a change of policies like any other. Once there is a policy, a second person approves it.
- **`managePermission`** in the request wins over the one in the file. Either has to be the plugin's own, for the whole
  installation. Without a plugin neither is used.
- **`operationTypes`** translates what the plugin called its own operations. An entry replaces exactly that text in `types`.
- **The same file again changes nothing.** A version that is here and says something else is refused.
- **Routes** are taken only while a plugin decides, and need `alert:write` as well. They wait like the policies, and replace
  those imported before for that plugin. A channel with a route that was made here keeps it. One that cannot be taken is
  named and holds nothing back. Without a plugin, set them with `PUT /api/v1/approval-notice-routes/{channelId}`.
- **Without `alert:read`** an export has no routes, and a dry run says nothing about channels.
- **Limits:** 500 routes, 500 policies and 10,000 versions, with what waits already, and version numbers up to 1,000,000.
- **One policy that cannot be taken holds back all,** unless `leaveOutInvalid` is true.
- A request that waits for approval holds at most 64 KiB. Import a longer history in parts, the newest versions first.
