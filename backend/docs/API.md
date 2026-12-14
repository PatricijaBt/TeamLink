# Fabula API guide for the frontend

This guide describes every endpoint of the Fabula REST API, how to authenticate, how lists are paged
and which errors to expect. Real-time events are described in [REALTIME.md](REALTIME.md).

The interactive reference with every field is generated from the code. It is served at
`http://localhost:8080/docs` (Swagger UI), and the OpenAPI file is at `http://localhost:8080/docs/openapi.json`.
You can generate Angular types or services from that file, for example with `openapi-generator` or `ng-openapi-gen`.

Contents:

1. [Basics](#1-basics)
2. [Authentication and sessions](#2-authentication-and-sessions)
3. [Profile](#3-profile)
4. [Invitations](#4-invitations)
5. [Channels](#5-channels)
6. [Channel members](#6-channel-members)
7. [Messages](#7-messages)
8. [Unread indicators](#8-unread-indicators)
9. [Search](#9-search)
10. [Notification center](#10-notification-center)
11. [Administration](#11-administration)
12. [Errors](#12-errors)
13. [Typical screens and the calls they make](#13-typical-screens-and-the-calls-they-make)

---

## 1. Basics

| | |
|---|---|
| Base URL (local) | `http://localhost:8080` |
| API prefix | `/api/v1` |
| Format | JSON (`Content-Type: application/json`), UTF-8 |
| Times | ISO-8601 in UTC, e.g. `2026-12-12T22:36:22.131943Z` |
| Ids | UUID strings |
| Enumerations | Upper-case strings, e.g. `PUBLIC`, `MANAGER` |
| Auth header | `Authorization: Bearer <token>` |
| Socket Service | `ws://localhost:8081/ws?token=<token>` (see [REALTIME.md](REALTIME.md)) |

Most endpoints live under `/api/v1/workspaces/{workspaceId}/...`. The `workspaceId` must be the workspace of
the session token, otherwise the API answers `403 WORKSPACE_MISMATCH`. Take it from `session.workspace.id`
after login.

Fields that have no value are returned as `null` (they are never left out).

**Paging.** Lists that can grow use a cursor. The response contains `nextCursor` (or, for message history,
`hasMoreBefore` / `hasMoreAfter`). To load the next page, send the value back as `?cursor=...`. A `null`
cursor means there is nothing more. Page sizes are fixed by the requirements: messages 50, search 20,
notifications 50, audit log 50.

**Client version (mobile).** Mobile clients send `X-Client-Version: 1.2.3`. If it is below the server minimum,
every request answers `426 CLIENT_UPGRADE_REQUIRED` and the app should ask the user to update. The web client
does not need to send it.

**Rate limit.** Login, registration, password reset and invitation endpoints accept a limited number of
requests per minute from one IP address. Above it they answer `429 TOO_MANY_REQUESTS` with `Retry-After: 60`.

**Health.** `GET /health` returns `{"status":"ok","database":"ok","time":"..."}` with no authentication.

---

## 2. Authentication and sessions

A session token is a random string bound to **one user, one workspace and one device**. Keep it in memory
in the web app (not in `localStorage`). It stays valid for 12 hours after the last request; every request
moves the expiry forward. There is no refresh token: on any `401` the client discards the token and shows the
login page.

Password rule (BR-18): at least 10 characters, with at least one letter and one digit.

`clientType` is `WEB`, `ANDROID` or `IOS` (default `WEB`). Administrator functions only work in `WEB` sessions.

### Register a workspace

`POST /api/v1/auth/register-workspace` (no auth) → `201` + session

```json
{ "workspaceName": "Acme", "email": "ada@acme.com", "displayName": "Ada Admin",
  "password": "Password123", "clientType": "WEB" }
```

The new user is the workspace's first administrator. Errors: `409 EMAIL_ALREADY_REGISTERED`, `422 VALIDATION_ERROR`.

Session response (also returned by select-workspace and invitation accept):

```json
{
  "token": "h7DrsPWZecBKyCERekz3ggull6dtZacO42DE5DoOL6w",
  "expiresAt": "2026-12-13T10:36:47.142032612Z",
  "user": { "id": "9f3e5c65-...", "email": "alice@fabula.demo", "displayName": "Alice Anderson" },
  "workspace": { "id": "96861c5e-...", "name": "Fabula Demo", "role": "MEMBER" }
}
```

### Log in

`POST /api/v1/auth/login` (no auth) → `200`

```json
{ "email": "alice@fabula.demo", "password": "Password123", "clientType": "WEB" }
```

Optional `workspaceId` logs straight into that workspace.

- If the user is an active member of exactly one workspace (or `workspaceId` was given):
  ```json
  { "status": "AUTHENTICATED", "session": { ...session... }, "loginTicket": null, "workspaces": null }
  ```
- If the user belongs to several workspaces, show a picker:
  ```json
  { "status": "WORKSPACE_SELECTION_REQUIRED", "session": null,
    "loginTicket": "eyJ...", "workspaces": [ { "id": "...", "name": "Acme", "role": "MEMBER" } ] }
  ```
  then call `POST /api/v1/auth/select-workspace` with `{ "loginTicket": "...", "workspaceId": "..." }` → session.
  The ticket is valid for 5 minutes (`401 LOGIN_TICKET_INVALID` after that).

Errors: `401 INVALID_CREDENTIALS` (same answer for unknown email and wrong password),
`423 LOGIN_BLOCKED` after 5 failed attempts in a row (blocked for 10 minutes; the message says how many minutes are left),
`403 NO_ACTIVE_WORKSPACE`, `403 NOT_A_MEMBER`.

### Current session

`GET /api/v1/auth/session` → `200`

```json
{ "sessionId": "ed63ca85-...", "user": { "id": "...", "email": "...", "displayName": "..." },
  "workspace": { "id": "...", "name": "Fabula Demo", "role": "MEMBER" }, "clientType": "WEB" }
```

Use it on app start to check a kept token and to read the current role. Roles can change while logged in
(the new rights apply at once), so read the role again after a `WORKSPACE_ROLE_CHANGED` notification.

### Log out

`POST /api/v1/auth/logout` → `204`. Ends only this session; other devices stay logged in.
The Socket Service closes this session's connection.

### Password reset (email)

1. `POST /api/v1/auth/password-reset/request` with `{ "email": "..." }` → `202`
   `{ "message": "If the address is registered, a reset link has been sent." }` (the same for unknown emails).
2. The email links to `{WEB_APP_URL}/reset-password/{token}`. The page asks for a new password and calls
   `POST /api/v1/auth/password-reset/confirm` with `{ "token": "...", "newPassword": "..." }` → `204`.
   The link is single-use and valid for 30 minutes (`400 RESET_TOKEN_INVALID` otherwise).
   All sessions of the user end; the user logs in again.

---

## 3. Profile

| Method | Path | Body | Result |
|---|---|---|---|
| GET | `/api/v1/me` | | `{ id, email, displayName, createdAt }` |
| PATCH | `/api/v1/me` | `{ "displayName": "New Name" }` | profile |
| POST | `/api/v1/me/password` | `{ "currentPassword": "...", "newPassword": "..." }` | `204` |

The email cannot be changed. A wrong current password gives `422` with a field error on `currentPassword`.
Changing the password ends all **other** sessions of the user; the current one stays valid.

---

## 4. Invitations

Only an administrator (web) can invite. The invitation link is single-use and expires after 7 days.

### Create

`POST /api/v1/workspaces/{ws}/admin/invitations` with `{ "email": "sam@acme.com" }` → `201`

```json
{ "id": "...", "email": "sam@acme.com", "status": "PENDING", "createdAt": "...", "expiresAt": "...",
  "token": "Qx3...", "inviteUrl": "http://localhost:4200/invite/Qx3...", "emailSent": true }
```

Show `inviteUrl` with a copy button; it is also emailed. Errors: `409 ALREADY_MEMBER`, `409 INVITATION_PENDING`.

### Invitation page (`/invite/:token` in the Angular app)

1. `GET /api/v1/invitations/{token}` (no auth) →
   `{ "workspace": { "id": "...", "name": "Acme" }, "email": "sam@acme.com", "expiresAt": "...", "accountExists": false }`
2. If `accountExists` is `false`, show name + password fields; otherwise only the password of the existing account.
3. `POST /api/v1/invitations/{token}/accept` with `{ "displayName": "Sam Smith", "password": "...", "clientType": "WEB" }`
   (existing account: only `password`) → `200` session. The user is now logged into that workspace.

Errors: `404 INVITATION_INVALID`, `409 INVITATION_USED`, `409 INVITATION_EXPIRED`, `409 INVITATION_REVOKED`,
`401 INVALID_CREDENTIALS` (wrong password of an existing account).

---

## 5. Channels

Base: `/api/v1/workspaces/{ws}/channels`

| Method | Path | Body | Result | Who |
|---|---|---|---|---|
| GET | `` | | `{ channels: [...], archivedChannels: [...] }` | anyone (own channels) |
| GET | `/browse?q=` | | `{ items: [...] }` public, not archived | anyone |
| POST | `` | `{ name, description?, visibility }` | `201` channel | anyone |
| GET | `/{channelId}` | | channel | members, admin (ghost) |
| PATCH | `/{channelId}` | `{ name?, description? }` | channel | manager, admin |
| POST | `/{channelId}/join` | | channel | public channels |
| POST | `/{channelId}/leave` | | `204` | members |
| POST | `/{channelId}/archive` | | channel | manager, admin |
| POST | `/{channelId}/restore` | | channel | manager, admin |
| DELETE | `/{channelId}` | `{ "confirmName": "general" }` | `204` | manager, admin |
| POST | `/{channelId}/read` | `{ "messageId": "..." }` | unread state | members |

Channel object:

```json
{
  "id": "26dbdb89-...", "name": "general", "description": "Company-wide announcements",
  "visibility": "PUBLIC", "createdByUserId": "7ada183f-...", "createdAt": "2026-12-12T22:36:22.131943Z",
  "archivedAt": null, "isArchived": false, "memberCount": 4,
  "myRole": "MEMBER", "isGhost": false, "unreadCount": 2, "hasUnread": true, "isMember": null
}
```

- `myRole` is `MANAGER`, `MEMBER`, or `null` when not a member.
- `isGhost` is `true` when an administrator opens a channel they are not a member of (ghost mode).
- `isMember` is filled only in browse results (to show *Join* or *Open*).
- `unreadCount` / `hasUnread`: see [section 8](#8-unread-indicators).

Rules: names are 1–80 characters and unique in the workspace (case-insensitive) → `409 CHANNEL_NAME_TAKEN`.
Descriptions are up to 250 characters. The workspace may limit how many channels one user creates →
`409 CHANNEL_LIMIT_REACHED`. The sidebar list is alphabetical; archived channels come separately
(show them in a collapsed group). Private channels cannot be joined, only added to (`403 PRIVATE_CHANNEL`).
A private channel the user cannot see answers `404 CHANNEL_NOT_FOUND`.

Archived channels are read-only. Sending, editing, pinning and channel edits answer `409 CHANNEL_ARCHIVED`.
Reading and search still work. Restoring a channel that is not archived answers `409 CHANNEL_NOT_ARCHIVED`.

Leaving: the last Channel Manager must first make someone else manager (`409 LAST_MANAGER`).
After leaving, history is not readable any more.

Deleting requires typing the exact name (`422` if it does not match). The channel disappears for everyone
at once, including search.

---

## 6. Channel members

Base: `/api/v1/workspaces/{ws}/channels/{channelId}`

| Method | Path | Body | Result | Who |
|---|---|---|---|---|
| GET | `/members?q=` | | `{ items: [member] }` managers first | members, admin |
| GET | `/member-candidates?q=` | | `{ items: [{ userId, displayName, email }] }` (max 20) | manager, admin |
| POST | `/members` | `{ "userId": "..." }` | `204` | manager, admin |
| DELETE | `/members/{userId}` | | `204` | manager, admin |
| PATCH | `/members/{userId}` | `{ "role": "MANAGER" }` or `MEMBER` | `204` | manager, admin |

Member object:

```json
{ "userId": "9f3e5c65-...", "displayName": "Alice Anderson", "email": "alice@fabula.demo",
  "role": "MEMBER", "joinedAt": "...", "deactivated": false, "presence": "ONLINE" }
```

`presence` is `ONLINE`, `AWAY` (no activity for 5 minutes) or `OFFLINE`. It changes live through
`presence.changed` events. Show "(deactivated)" after the name when `deactivated` is true.

The affected user gets a notification when added, removed, promoted or demoted. Errors:
`409 ALREADY_CHANNEL_MEMBER`, `409 LAST_MANAGER` (the last manager cannot be removed or demoted),
`422` (only active workspace members can be added).

---

## 7. Messages

Base: `/api/v1/workspaces/{ws}/channels/{channelId}`

| Method | Path | Body | Result | Who |
|---|---|---|---|---|
| GET | `/messages?before=&after=&around=&limit=` | | page | members, admin (ghost) |
| POST | `/messages` | `{ clientMessageId, body }` | `201` (new) or `200` (retry) message | members |
| GET | `/messages/{messageId}` | | message | members, admin |
| PATCH | `/messages/{messageId}` | `{ "body": "..." }` | message | author only |
| DELETE | `/messages/{messageId}` | | `204` | author, manager, admin |
| GET | `/pins` | | `{ items: [message] }` newest pin first | members, admin |
| PUT | `/messages/{messageId}/pin` | | message | manager, admin |
| DELETE | `/messages/{messageId}/pin` | | message | manager, admin |

Message object:

```json
{
  "id": "ef49e9d9-...", "channelId": "26dbdb89-...", "clientMessageId": "14f7d973-...",
  "author": { "id": "f3cbd10a-...", "displayName": "Bob Brown", "deactivated": false },
  "body": "Hello! <@9f3e5c65-bddb-43d2-bffe-b4f61b72fe3f> can you share the project plan?",
  "isDeleted": false, "isEdited": false, "editedAt": null, "createdAt": "2026-12-12T22:36:22.362683Z",
  "deletedAt": null, "pinnedAt": null, "pinnedByUserId": null,
  "mentionedUserIds": ["9f3e5c65-bddb-43d2-bffe-b4f61b72fe3f"],
  "mentions": [ { "id": "9f3e5c65-bddb-43d2-bffe-b4f61b72fe3f", "displayName": "Alice Anderson", "deactivated": false } ]
}
```

**Sending.** Generate a new UUID as `clientMessageId` for each message and keep it when retrying. A retry
with the same id returns the stored message with `200` and does not create a duplicate. Show "sending" until
the response arrives. The body must not be empty or only spaces and can be at most 4000 characters (Unicode)
→ `422 VALIDATION_ERROR` with a field error on `body`. Keep the typed text when an error comes back.
Ghost-mode administrators cannot send (`403 NOT_CHANNEL_MEMBER`) until they join.

**Mentions.** Write a mention in the body as `<@userId>`. Use `GET .../members?q=` for the @ suggestions.
Only channel members can be mentioned (`422`). When rendering, replace each `<@id>` with the highlighted
display name from `mentions`, which lists every mentioned user (`id`, `displayName`, `deactivated`, current
values, so a later rename shows the new name). `mentions` is empty for deleted messages. `mentionedUserIds`
holds the same ids and is kept for compatibility.

**History.** Without parameters you get the latest 50 messages. Every page is in chronological order
(oldest first).

- Scrolling up: `?before={id of the oldest loaded message}` while `hasMoreBefore` is true.
- After a reconnect: `?after={id of the newest loaded message}` while `hasMoreAfter` is true. This fills the gap
  without duplicates.
- Opening a search result or a pinned message: `?around={messageId}`.
- `limit` is 1–100 (default 50).

```json
{ "items": [ ...messages... ], "hasMoreBefore": true, "hasMoreAfter": false }
```

**Edit.** Only the author can edit their message. Deleted messages (`409 MESSAGE_DELETED`) and messages in
archived channels cannot be edited. Show "edited" with `editedAt`.

**Delete.** The author, a Channel Manager or an administrator can delete. A deleted message stays in the
history as a placeholder: `isDeleted: true`, `body: null`. Show "message deleted". A deleted pinned message is
unpinned.

**Pins.** At most 50 per channel (`409 PIN_LIMIT_REACHED`). Clicking a pin opens history `?around=` it.

Other errors: `404 MESSAGE_NOT_FOUND`, `403 NOT_MESSAGE_AUTHOR`, `403 NOT_CHANNEL_MANAGER`.

---

## 8. Unread indicators

Each channel in `GET .../channels` has `unreadCount` (unread messages, not counting the user's own and deleted
ones) and `hasUnread`. Show the count, or show the name in bold when `hasUnread` is true.

When the user has the channel open and sees the newest message, call

`POST /api/v1/workspaces/{ws}/channels/{channelId}/read` with `{ "messageId": "<newest visible message id>" }` →

```json
{ "channelId": "...", "unreadCount": 0, "hasUnread": false, "lastReadMessageId": "..." }
```

The read position is stored on the server and only moves forward, so all devices agree. Other devices get a
`channel.unread` event. New messages from others also send `channel.unread` with the new count.

---

## 9. Search

`GET /api/v1/workspaces/{ws}/search/messages?q=plan&cursor=` → 20 results per page, newest first

```json
{
  "items": [
    {
      "messageId": "81f0f8ba-...",
      "channel": { "id": "c6f83648-...", "name": "project-x" },
      "author": { "id": "9f3e5c65-...", "displayName": "Alice Anderson", "deactivated": false },
      "createdAt": "2026-12-12T22:36:22.600907Z",
      "snippet": { "text": "Here is the plan: design in week 1, build in weeks 2–4.",
                   "highlights": [ { "start": 12, "length": 4 } ] }
    }
  ],
  "nextCursor": null
}
```

Searches all channels the user is a member of, including archived ones. Case-insensitive. Deleted messages are
never returned. `q` must be at least 2 characters (`422`). Matching and snippets use the readable text: every
`<@userId>` is replaced with `@DisplayName` first, so `snippet.text` never contains mention tokens (raw or cut
in half), searching for a mentioned name (e.g. `@alice`) finds the message, and the token's id never matches.
Highlight `snippet.text` using the `highlights` character ranges. Selecting a result opens the channel with `?around={messageId}`.

---

## 10. Notification center

Base: `/api/v1/workspaces/{ws}/notifications`

| Method | Path | Result |
|---|---|---|
| GET | `?cursor=` | latest 50 entries + `unreadCount` + `nextCursor` |
| POST | `/{notificationId}/read` | `204` |
| POST | `/read-all` | `204` |

```json
{
  "items": [
    { "id": "bed6602e-...", "type": "CHANNEL_MEMBER_ADDED", "text": "Bob Brown added you to #project-x",
      "channelId": "c6f83648-...", "actorUserId": "f3cbd10a-...",
      "createdAt": "2026-12-12T22:36:22.569339Z", "readAt": null }
  ],
  "unreadCount": 1,
  "nextCursor": null
}
```

`unreadCount` is the number for the bell icon. `channelId` (when not null) is the link target. Types:
`CHANNEL_MEMBER_ADDED`, `CHANNEL_MEMBER_REMOVED`, `CHANNEL_MANAGER_GRANTED`, `CHANNEL_MANAGER_REVOKED`,
`CHANNEL_ARCHIVED`, `CHANNEL_RESTORED`, `CHANNEL_RENAMED`, `CHANNEL_DELETED`, `WORKSPACE_ROLE_CHANGED`.
Only the last 30 days are kept. New entries arrive live as `notification.created`; reads on another device
arrive as `notification.read`.

---

## 11. Administration

Base: `/api/v1/workspaces/{ws}/admin`. Requires the `ADMINISTRATOR` role and, except for the audit log,
a `WEB` session (`403 WEB_CLIENT_ONLY` from mobile). Members get `403 FORBIDDEN`.

### User directory

`GET /users?q=&status=` (`status` = `ACTIVE` or `DEACTIVATED`; `q` searches name and email) →

```json
{ "items": [ { "userId": "...", "displayName": "Alice Anderson", "email": "alice@fabula.demo",
               "role": "MEMBER", "status": "ACTIVE", "registeredAt": "...", "deactivatedAt": null } ] }
```

`GET /users/{userId}/events?cursor=` → the audit entries concerning this user (same format as the audit log).

### Change role

`PATCH /users/{userId}/role` with `{ "role": "ADMINISTRATOR" }` or `MEMBER` → directory user.
The user is notified and the change is audited. The last active administrator cannot be demoted
(`409 LAST_ADMINISTRATOR`). A deactivated user must be reactivated first (`409 USER_DEACTIVATED`).

### Deactivate and reactivate

1. `GET /users/{userId}/deactivation-check` →
   ```json
   { "channelsNeedingManager": [
       { "channelId": "...", "name": "project-x", "visibility": "PRIVATE",
         "members": [ { "id": "...", "displayName": "Alice Anderson" } ] } ] }
   ```
   These are channels where the user is the only active Channel Manager. If the list is empty, skip step 2.
2. Let the admin choose a new manager for each channel (any active workspace member; `members` lists the current
   channel members as suggestions, someone else is added to the channel).
3. `POST /users/{userId}/deactivate` with
   ```json
   { "replacements": [ { "channelId": "...", "userId": "..." } ] }
   ```
   (body optional when nothing needs a replacement) → directory user with `status: "DEACTIVATED"`.
   Without a replacement for every listed channel: `409 REPLACEMENT_MANAGER_REQUIRED` (nothing changes).
   The user's sessions in this workspace end at once and their WebSocket connections close.
   Past messages show "(deactivated)" after their name.

`POST /users/{userId}/reactivate` → the user can log in again and has their previous channel memberships.

The last active administrator cannot be deactivated (`409 LAST_ADMINISTRATOR`). Other errors:
`404 USER_NOT_FOUND`, `409 USER_ALREADY_DEACTIVATED`, `409 USER_ALREADY_ACTIVE`.

### Audit log

`GET /audit-log?from=&to=&actorUserId=&action=&cursor=` → 50 entries per page, newest first.
`from` and `to` are ISO-8601 instants (`to` is exclusive), e.g. `from=2026-12-01T00:00:00Z`.
`action` is one of `INVITATION_CREATED`, `ROLE_CHANGED`, `USER_DEACTIVATED`, `USER_REACTIVATED`,
`CHANNEL_ARCHIVED`, `CHANNEL_RESTORED`, `CHANNEL_DELETED`, `MESSAGE_DELETED_BY_MODERATOR`,
`WORKSPACE_SETTINGS_CHANGED`. For the actor filter use the ids from the user directory.

```json
{
  "items": [
    {
      "id": "...", "occurredAt": "2026-12-12T22:40:01.12Z", "action": "MESSAGE_DELETED_BY_MODERATOR",
      "actor": { "id": "...", "displayName": "Ada Admin" },
      "target": { "type": "MESSAGE", "id": "...", "label": "Message in #general" },
      "targetUser": { "id": "...", "displayName": "Carol Clark" },
      "details": { "channelId": "...", "channelName": "general", "authorUserId": "..." },
      "deletedMessage": {
        "content": "The original text",
        "author": { "id": "...", "displayName": "Carol Clark" },
        "deletedBy": { "id": "...", "displayName": "Ada Admin" },
        "channel": { "id": "...", "name": "general" },
        "deletedAt": "2026-12-12T22:40:01.11Z",
        "mentions": [ { "id": "...", "displayName": "Alice Anderson", "deactivated": false } ]
      }
    }
  ],
  "nextCursor": "..."
}
```

Show time, `actor.displayName`, `action` and `target.label` in the table. `deletedMessage` is present only for
moderator deletions; `content` becomes `null` once the audit period has passed. `deletedMessage.mentions`
resolves the `<@userId>` tokens in `content` like a message's `mentions`, and is empty once `content` is `null`. `details` holds extra data per
action (e.g. `from`/`to` for role changes, old and new values for settings).

### Workspace settings

`GET /settings` → `{ "auditRetentionDays": 90, "maxChannelsPerUser": null, "updatedAt": "..." }`

`PUT /settings` with `{ "auditRetentionDays": 180, "maxChannelsPerUser": 10 }` → settings.
`auditRetentionDays` is 30–3650 (`422` otherwise). `maxChannelsPerUser: null` means no limit.
Changes are audited. Deleted message content is removed for good once it is older than the audit period
(a job runs every day).

### All channels and ghost mode

`GET /channels` →

```json
{ "items": [ { "id": "...", "name": "project-x", "description": "...", "visibility": "PRIVATE",
               "memberCount": 2, "managers": [ { "id": "...", "displayName": "Bob Brown" } ],
               "isArchived": false, "archivedAt": null, "isMember": false } ] }
```

Every channel, private ones included. To open one, use the normal channel, member and message endpoints. When
the administrator is not a member, the channel object has `isGhost: true`: they can read, manage members,
edit, archive, restore, delete, pin and delete messages, but cannot send or edit messages unless they join
(`POST .../join` works for private channels too for administrators).

---

## 12. Errors

Every error has the same body:

```json
{ "code": "VALIDATION_ERROR", "message": "Message cannot be empty",
  "fieldErrors": [ { "field": "body", "message": "Message cannot be empty" } ] }
```

`message` is a readable English text you can show as-is. `fieldErrors` is only present for validation errors;
show each one next to its form field. Use `code` for logic.

| Status | Codes | What the client does |
|---|---|---|
| 400 | `BAD_REQUEST`, `RESET_TOKEN_INVALID` | Malformed request or invalid cursor/link |
| 401 | `SESSION_INVALID`, `UNAUTHORIZED`, `INVALID_CREDENTIALS`, `LOGIN_TICKET_INVALID` | Drop the token, go to login (except on the login form itself) |
| 403 | `FORBIDDEN`, `WORKSPACE_MISMATCH`, `WEB_CLIENT_ONLY`, `NOT_CHANNEL_MEMBER`, `NOT_CHANNEL_MANAGER`, `NOT_MESSAGE_AUTHOR`, `PRIVATE_CHANNEL`, `NOT_A_MEMBER`, `NO_ACTIVE_WORKSPACE` | Show the message; hide the action |
| 404 | `NOT_FOUND`, `CHANNEL_NOT_FOUND`, `MESSAGE_NOT_FOUND`, `USER_NOT_FOUND`, `NOTIFICATION_NOT_FOUND`, `INVITATION_INVALID` | Show "not found" / remove from the UI |
| 409 | `CHANNEL_NAME_TAKEN`, `CHANNEL_LIMIT_REACHED`, `CHANNEL_ARCHIVED`, `CHANNEL_NOT_ARCHIVED`, `ALREADY_CHANNEL_MEMBER`, `LAST_MANAGER`, `MESSAGE_DELETED`, `PIN_LIMIT_REACHED`, `EMAIL_ALREADY_REGISTERED`, `ALREADY_MEMBER`, `INVITATION_PENDING`, `INVITATION_USED`, `INVITATION_EXPIRED`, `INVITATION_REVOKED`, `LAST_ADMINISTRATOR`, `REPLACEMENT_MANAGER_REQUIRED`, `USER_DEACTIVATED`, `USER_ALREADY_DEACTIVATED`, `USER_ALREADY_ACTIVE` | Show the message |
| 422 | `VALIDATION_ERROR` | Show `fieldErrors` on the form |
| 423 | `LOGIN_BLOCKED` | Login blocked for 10 minutes |
| 426 | `CLIENT_UPGRADE_REQUIRED` | Mobile: ask to update the app |
| 429 | `TOO_MANY_REQUESTS` | Wait `Retry-After` seconds |
| 500 | `INTERNAL_ERROR` | Generic error message |

---

## 13. Typical screens and the calls they make

**App start.** If a token is kept in memory: `GET /api/v1/auth/session`. On `401`, show login.
Then open the WebSocket.

**Login page.** `POST /auth/login` → maybe workspace picker → `POST /auth/select-workspace`.
Links: "Forgot password" → `POST /auth/password-reset/request`.

**Main layout.** Sidebar: `GET /channels`. Bell: `GET /notifications`. Connect to the Socket Service.
Update the sidebar from `channel.unread`, `channel.updated` and `membership.changed`, and the bell from
`notification.created` / `notification.read`.

**Channel view.** `GET /channels/{id}`, `GET /channels/{id}/messages`, `GET /channels/{id}/pins`,
`GET /channels/{id}/members` (for presence and @ suggestions). When the newest message is visible:
`POST /channels/{id}/read`. Live: `message.created/updated/deleted` with this `channelId`. When the user has
scrolled up and a new message arrives, show a "New messages" button instead of scrolling.

**Browse channels.** `GET /channels/browse?q=` and `POST /channels/{id}/join`.

**Channel settings (managers).** `PATCH /channels/{id}`, members endpoints, archive/restore, delete.

**Search box.** `GET /search/messages?q=` (from 2 characters), then open with `?around=`.

**Profile.** `GET/PATCH /me`, `POST /me/password`.

**Admin area (web).** Users (`/admin/users`, role, deactivate flow), invitations (`POST /admin/invitations`),
audit log, settings, all channels.

**Invite page** `/invite/:token` and **reset page** `/reset-password/:token` in the Angular router, as described
in sections 4 and 2.
