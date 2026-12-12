# TeamLink channels: tables and permissions

PR #3 (feature/channels) adds two tables, `channel` and `channel_membership`, and one `ChannelPermissionService` that every channel and message endpoint calls. Ghost mode is not stored: an administrator's access to a channel is computed at runtime.

Files:

- `core-backend/src/main/resources/db/migration/V1__workspaces.sql` (workspace tables, agreed with PR #1)
- `core-backend/src/main/resources/db/migration/V3__channels.sql`
- `core-backend/src/test/resources/db/schema-smoke-test.sql` (tested on PostgreSQL 16)

## Tables

Enums are `VARCHAR` + `CHECK`, so JPA `@Enumerated(EnumType.STRING)` maps them with no custom types.

| Table | File | Key constraints |
| --- | --- | --- |
| `users` | V1 | Unique `lower(email)` (BR-19) |
| `workspace` | V1 | Name 1–150 chars |
| `workspace_membership` | V1 | Unique (workspace, user); role MEMBER/ADMINISTRATOR; status ACTIVE/DEACTIVATED; `deactivated_at` set exactly when DEACTIVATED |
| `workspace_settings` | V1 | `audit_retention_days` 30–3650, default 90; `max_channels_per_user` NULL = no limit; `fallback_admin_id` must be a member of the same workspace |
| `channel` | V3 | Name 1–80 chars, description ≤ 250 (BR-12); unique `(workspace_id, lower(name))` among non-deleted channels; soft delete via `deleted_at` |
| `channel_membership` | V3 | Unique (channel, user); role MEMBER/MANAGER; composite FKs force the user to be a member of the channel's workspace |

A deferred constraint trigger checks at commit that every non-deleted channel has at least one MANAGER row (BR-03). It is a safety net; the service checks first and returns a clean 409.

Differences from the FABULA data model (sections 6.2 and 6.5):

- Channel role GHOST is not stored (see the next section).
- `channel_membership` has an extra `workspace_id` column for the composite FKs.
- `channel` has an extra `updated_at`.
- `last_read_message_id` is added in PR #6, because the `message` table does not exist yet.
- The user table is named `users`, because `user` is reserved in PostgreSQL.

The smoke test covers 10 cases: duplicate name in another case, user from another workspace, channel with no manager, demoting the last manager, name reuse after delete, and bad settings values.

## Effective channel role

`ChannelPermissionService` computes one effective role per (session, channel) from two facts: the user's `channel_membership` row, if any, and whether the user is an active ADMINISTRATOR on a WEB session. Admin powers are web-only (BR-20), so an admin on a mobile session is treated as a plain member.

| Membership row | Web admin? | Effective role |
| --- | --- | --- |
| MANAGER | any | MANAGER |
| MEMBER | yes | MEMBER + manager functions |
| MEMBER | no | MEMBER |
| none | yes | GHOST |
| none | no, public channel | OUTSIDER (can see it in Browse and join) |
| none | no, private channel | NONE (the channel does not exist for them: 404) |

Ghost is derived, not stored, for three reasons. A stored GHOST row would be counted as a member, get unread counters, and be offered for @mentions, so every query would have to filter it out. It would also need cleanup when the admin is demoted. Deriving it means a role change applies on the next request with nothing to update, which FR-ADM-04 requires.

A ghost can read history and use every Channel Manager function (FR-CH-05 to 09, FR-MSG-05, 06). A ghost cannot send or edit messages; to do that the admin adds themselves as a member (FR-ADM-09).

Deactivated users keep their rows (BR-09). They are left out of member counts, mention suggestions and the "active managers" count used by the last-manager rule.

## Permission matrix

Permission names follow the FABULA RBAC list (section 4.2). "Mgr" means MANAGER, or MEMBER with web admin rights. The last column says what happens when the channel is archived.

| Permission | Requirement | Outsider (public) | Member | Mgr | Ghost | Archived |
| --- | --- | --- | --- | --- | --- | --- |
| `Channel.Create` | FR-CH-01 | any workspace member, within the limit | | | | n/a |
| `Channel.ViewMetadata` (name, description, member count) | FR-CH-03 | yes | yes | yes | yes | yes |
| `Channel.Join` | FR-CH-03 | yes | already in | already in | via `ManageMembers` on self | 409 |
| `Channel.ReadHistory` and search | BR-04, FR-MSG-03, 07 | no | yes | yes | yes | yes |
| `Channel.ListMembers` | FR-CH-05 | no | yes | yes | yes | yes |
| `Channel.Leave` | FR-CH-04 | n/a | yes | yes, unless last manager | n/a | yes |
| `Channel.ManageMembers` (add, remove) | FR-CH-05 | no | no | yes | yes | yes |
| `Channel.ManageManagers` (promote, demote) | FR-CH-05 | no | no | yes | yes | yes |
| `Channel.Edit` (name, description) | FR-CH-07 | no | no | yes | yes | 409 |
| `Channel.Archive` / `Restore` | FR-CH-08 | no | no | yes | yes | restore only |
| `Channel.Delete` | FR-CH-09 | no | no | yes | yes | yes |
| `Channel.ViewAll` (admin list) | FR-ADM-09 | web admin only, not per channel | | | | |
| `Message.Send` | FR-MSG-01 | no | yes | yes | no | 409 |
| `Message.EditOwn` | FR-MSG-04 | no | yes | yes | no | 409 |
| `Message.DeleteOwn` | FR-MSG-05 | no | yes | yes | n/a | yes |
| `Message.DeleteAny` | FR-MSG-05 | no | no | yes | yes | yes |
| `Message.Pin` / `Unpin` | FR-MSG-06 | no | no | yes | yes | 409 |

The message permissions are defined in PR #3 so the service is complete; the endpoints that use them come in PR #6.

## Check order and error codes

Every protected channel request runs these checks in this order, and stops at the first failure. The order matters: a private channel must answer 404 before any 403, so outsiders cannot learn it exists.

1. Session valid, not expired or revoked: else 401.
2. Path `workspaceId` equals the session's workspace: else 403 `WORKSPACE_MISMATCH`.
3. Channel exists in this workspace and `deleted_at IS NULL`: else 404 `CHANNEL_NOT_FOUND`.
4. Private channel and effective role NONE: 404 `CHANNEL_NOT_FOUND`.
5. Effective role lacks the permission: 403 `CHANNEL_PERMISSION_DENIED`, or 403 `NOT_CHANNEL_MEMBER` for reading a public channel without joining.
6. Channel archived and the action is blocked when archived: 409 `CHANNEL_ARCHIVED`.
7. Business rules, inside the transaction.

| Code | Status | When |
| --- | --- | --- |
| `CHANNEL_NAME_TAKEN` | 409 | Name already used in the workspace, any case (BR-12) |
| `CHANNEL_LIMIT_REACHED` | 422 | User already created `max_channels_per_user` non-deleted channels |
| `LAST_MANAGER` | 409 | Leave, demote or remove would leave no active manager (BR-03) |
| `ALREADY_MEMBER` | 409 | Join or add a user who is already a member |
| `USER_NOT_ACTIVE` | 422 | Add a user who is not an ACTIVE member of the workspace |
| `CONFIRMATION_MISMATCH` | 422 | Delete with a typed name that does not match (FR-CH-09) |
| `CHANNEL_ARCHIVED` | 409 | Write action on an archived channel (FR-CH-08) |
| `VALIDATION_FAILED` | 400 | Name blank or over 80 chars, description over 250 |

All use the shared error body `{ code, message, fieldErrors[] }` from PR #1.

## Archived channels, last manager and concurrency

**Archived.** FR-CH-08 lists exactly what an archived channel rejects: sending, editing, pinning and channel edits. The service rejects those plus Join (Browse already hides archived channels). Reading, search, leave, membership changes, moderator deletes, restore and delete stay allowed.

**Last manager (BR-03).** Leave, demote and remove-manager are allowed only if at least one other MANAGER row remains whose user is ACTIVE in the workspace. Counting only active managers means a manager cannot leave the channel to a deactivated colleague. If every manager is deactivated, admins already act as managers through the effective role, and the fallback admin's "channels without a manager" list (FR-ADM-05, PR #7) is this query:

```sql
SELECT c.* FROM channel c
WHERE c.workspace_id = :ws AND c.deleted_at IS NULL
  AND NOT EXISTS (
    SELECT 1 FROM channel_membership m
    JOIN workspace_membership w ON w.workspace_id = m.workspace_id AND w.user_id = m.user_id
    WHERE m.channel_id = c.id AND m.role = 'MANAGER' AND w.status = 'ACTIVE');
```

**Concurrency.** Two managers demoting each other at the same moment could both pass a simple count check. Every membership, role and lifecycle change therefore starts with `SELECT ... FROM channel WHERE id = ? FOR UPDATE`, which serialises changes per channel. Channel creation locks the creator's `workspace_membership` row so two parallel creates cannot both pass the limit. A duplicate name race is caught by the unique index and mapped to 409 `CHANNEL_NAME_TAKEN`.

**Creation limit.** It counts non-deleted channels the user created in the workspace, archived ones included. Deleting a channel frees a slot.

**Delete.** Sets `deleted_at`, frees the name, and keeps rows for the audit period. The daily cleanup job in PR #7 hard-deletes channels older than the retention; memberships go with them by cascade.

## Endpoints for PR #3

All paths start with `/api/v1/workspaces/{workspaceId}`. Lists use cursor pagination (`limit`, `cursor`).

| Method and path | Permission | Requirement | Real-time event |
| --- | --- | --- | --- |
| `GET /channels` (my channels, archived flagged) | member | FR-CH-03 | |
| `GET /channels/browse?query=` | any member | FR-CH-03 | |
| `POST /channels` | `Channel.Create` | FR-CH-01 | `membership.changed` |
| `GET /channels/{id}` | `ViewMetadata` | FR-CH-03 | |
| `PATCH /channels/{id}` | `Channel.Edit` | FR-CH-07 | `channel.updated` |
| `POST /channels/{id}/archive`, `/restore` | `Channel.Archive` | FR-CH-08 | `channel.updated` |
| `DELETE /channels/{id}?confirmName=` | `Channel.Delete` | FR-CH-09 | `channel.updated` |
| `POST /channels/{id}/join` | `Channel.Join` | FR-CH-03 | `membership.changed` |
| `POST /channels/{id}/leave` | `Channel.Leave` | FR-CH-04 | `membership.changed` |
| `GET /channels/{id}/members` | `ListMembers` | FR-CH-05 | |
| `GET /channels/{id}/member-candidates?query=` | `ManageMembers` | FR-CH-05 | |
| `POST /channels/{id}/members` | `ManageMembers` | FR-CH-05 | `membership.changed` |
| `DELETE /channels/{id}/members/{userId}` | `ManageMembers` | FR-CH-05 | `membership.changed` |
| `PATCH /channels/{id}/members/{userId}` (role) | `ManageManagers` | FR-CH-05 | `membership.changed` |
| `GET /admin/channels` | `Channel.ViewAll` | FR-ADM-09 | |

`member-candidates` returns ACTIVE workspace members who are not in the channel, matched by name or email. Managers need it because the user directory (FR-ADM-03) is admin-only.

## Dependencies on other PRs

| PR | Needed from it |
| --- | --- |
| #1 foundation | Maven module `core-backend`, Flyway setup, `audit_event` table, error body, event-publishing interface |
| #2 auth | Session principal with `userId`, `workspaceId`, workspace role and `clientType` |
| #4 socket-service | Consumes `membership.changed` to add or drop channel subscriptions |
| #6 messages | Adds `message` and `channel_membership.last_read_message_id`; calls the same permission service |
| #7 admin-notifications | Turns PR #3 domain events into notification rows (FR-CH-05 "affected user is notified"); cleanup job |

Flyway versions are one per PR to avoid collisions in parallel work: V1 foundation, V2 auth, V3 channels, V5 invitations, V6 messages, V7 admin.
