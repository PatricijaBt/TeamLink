# Fabula real-time guide (Socket Service)

Real-time updates come from the **Socket Service**, a separate service next to the REST API.
Clients only *receive* events over the WebSocket. Every change (send, edit, delete, pin, join...) still goes
through the REST API described in [API.md](API.md).

## Connecting

```
ws://localhost:8081/ws?token=<session token>
```

- Use the same session token as for the REST API. Browsers cannot set headers on a WebSocket, so the token
  goes in the query string. In production use `wss://`.
- An invalid, expired or revoked token, or a deactivated user, is refused during the handshake with HTTP 401.
  In the browser this shows up as a close before `open`. Check the session with `GET /api/v1/auth/session`;
  on `401` go to login.
- After connecting the client automatically receives the events for every channel the user is a member of,
  plus their own notifications and the presence of people in the workspace. There is nothing to subscribe to.
- Open one connection per tab or app instance. Several devices of the same user each get every event.

## Messages from the client

Only a keep-alive ping:

```json
{ "type": "ping" }
```

The server answers `{ "type": "pong" }`. Send it every 30 seconds so proxies do not close an idle connection.
Anything else is ignored.

## When the server closes the connection

| Close code | Meaning | What to do |
|---|---|---|
| `4001` `SESSION_ENDED` | The session ended: logout, password change or reset, deactivation, or expiry | Do not reconnect. Discard the token and show login. |
| other / network loss | Server restart or network problem | Reconnect with increasing delay (below) |

## Reconnecting

Reconnect automatically with increasing delay, for example 1 s, 2 s, 4 s, 8 s, up to 30 s, plus a little
random jitter. Show a "Reconnecting…" indicator meanwhile. Reset the delay after a successful connection.

Events sent while the client was disconnected are **not** replayed. The REST API is the source of truth, so
after every reconnect:

1. Reload the sidebar: `GET /channels` (unread counts, new or removed channels).
2. For the open channel, load what was missed: `GET .../messages?after={id of the newest loaded message}`,
   repeating while `hasMoreAfter` is true. Also reload the messages you have, if you want edits and deletions
   made during the gap (or simply reload the latest page).
3. Reload the bell: `GET /notifications`.
4. Reload the member list if it is shown (presence).

## Event envelope

Every server event has the same shape:

```json
{
  "eventId": "6c0f4f7e-2f1a-4b0e-9b7e-0d1c2e3f4a5b",
  "type": "message.created",
  "occurredAt": "2026-12-12T22:36:22.362683Z",
  "workspaceId": "96861c5e-e54a-44d6-b2e8-28156f55a1d7",
  "channelId": "26dbdb89-cee4-48f7-9cf6-2b4a35635b84",
  "payload": { }
}
```

- `channelId` is `null` for events that do not belong to a channel.
- Ignore an event whose `eventId` you have already handled (duplicates are possible).
- The payload never contains the text of a deleted message.

## Events

### `message.created`, `message.updated`, `message.deleted`

Sent to all members of the channel. `payload.message` is the same message object as in the REST API. It includes
`mentions` (the names of the mentioned users), so show the names straight from the event without another request.
In `message.deleted`, `mentions` is empty.

```json
{ "type": "message.created", "channelId": "...", "payload": { "message": { "id": "...", "body": "Hi <@...>", "author": { ... }, "mentionedUserIds": ["..."], "mentions": [ { "id": "...", "displayName": "Alice Anderson", "deactivated": false } ], ... } } }
```

- `message.created`: append it if the channel is open (and if it is your own message that you sent from this
  tab, match it by `clientMessageId` and replace the "sending" item). If the user has scrolled up, show a
  "New messages" button instead of scrolling.
- `message.updated`: the message was edited, pinned or unpinned. Replace it by `id`; update the pinned panel.
- `message.deleted`: replace it with the "message deleted" placeholder (`isDeleted: true`, `body: null`) and
  remove it from the pinned panel.

### `channel.updated`

Sent to all members of the channel.

```json
{ "type": "channel.updated", "channelId": "...",
  "payload": { "change": "RENAMED",
               "channel": { "id": "...", "name": "new-name", "description": "...", "visibility": "PUBLIC",
                            "archivedAt": null, "deleted": false } } }
```

`change` is `EDITED`, `RENAMED`, `ARCHIVED`, `RESTORED` or `DELETED`. Update the sidebar and header. Archived
channels move to the archived group and become read-only. Deleted channels disappear; if it is open, leave it.

### `channel.unread`

Sent only to the user concerned (all their devices).

```json
{ "type": "channel.unread", "channelId": "...", "payload": { "channelId": "...", "unreadCount": 3, "hasUnread": true } }
```

Update the sidebar badge. It is sent when someone else posts, when a message is deleted, and when the user
marks the channel read on any device.

### `membership.changed`

Sent to the channel members and to the user concerned.

```json
{ "type": "membership.changed", "channelId": "...",
  "payload": { "channelId": "...", "userId": "...", "change": "ADDED", "role": "MEMBER" } }
```

`change` is `JOINED`, `ADDED`, `LEFT`, `REMOVED` or `ROLE_CHANGED`; `role` is the new channel role
(`null` when the user left or was removed).

- If `userId` is the current user: `JOINED`/`ADDED` → reload the sidebar (`GET /channels`);
  `LEFT`/`REMOVED` → remove the channel from the sidebar and close it if open (events for it stop at once);
  `ROLE_CHANGED` → update `myRole` (show or hide manager actions).
- Otherwise update the member list of that channel if it is shown.

### `notification.created`

Sent to the recipient. `payload` is the notification object from the REST API.

```json
{ "type": "notification.created", "channelId": "...",
  "payload": { "id": "...", "type": "CHANNEL_MEMBER_ADDED", "text": "Bob Brown added you to #project-x",
               "channelId": "...", "actorUserId": "...", "createdAt": "...", "readAt": null } }
```

Add it at the top of the list and increase the bell counter. For `WORKSPACE_ROLE_CHANGED`, reload
`GET /auth/session` to get the new role.

### `notification.read`

Sent to the user's devices when entries were marked read on one of them.

```json
{ "type": "notification.read", "channelId": null,
  "payload": { "notificationIds": ["...", "..."], "readAt": "2026-12-12T22:50:00Z" } }
```

Set `readAt` on those entries and lower the counter.

### `presence.changed`

Sent to everyone connected to the workspace.

```json
{ "type": "presence.changed", "channelId": null,
  "payload": { "userId": "...", "status": "AWAY" } }
```

`status` is `ONLINE` (connected and active), `AWAY` (connected, but no API activity for 5 minutes) or
`OFFLINE` (no open connection). The initial state comes from `presence` in `GET .../members`.

## Angular example

A small service using RxJS. It reconnects with backoff, sends the keep-alive, ignores duplicates and stops on
`4001`.

```ts
import { Injectable, NgZone } from '@angular/core';
import { Subject, Observable, filter } from 'rxjs';

export interface FabulaEvent<T = any> {
  eventId: string;
  type: string;
  occurredAt: string;
  workspaceId: string;
  channelId: string | null;
  payload: T;
}

@Injectable({ providedIn: 'root' })
export class RealtimeService {
  private socket?: WebSocket;
  private events$ = new Subject<FabulaEvent>();
  private seen = new Set<string>();
  private attempt = 0;
  private pingTimer?: any;
  private token?: string;
  readonly reconnecting$ = new Subject<boolean>();
  readonly sessionEnded$ = new Subject<void>();
  readonly reconnected$ = new Subject<void>();

  constructor(private zone: NgZone) {}

  connect(token: string): void {
    this.token = token;
    this.open();
  }

  disconnect(): void {
    this.token = undefined;
    clearInterval(this.pingTimer);
    this.socket?.close();
  }

  on<T = any>(type: string): Observable<FabulaEvent<T>> {
    return this.events$.pipe(filter(e => e.type === type)) as Observable<FabulaEvent<T>>;
  }

  private open(): void {
    if (!this.token) return;
    const ws = new WebSocket(`ws://localhost:8081/ws?token=${encodeURIComponent(this.token)}`);
    this.socket = ws;

    ws.onopen = () => {
      const wasReconnect = this.attempt > 0;
      this.attempt = 0;
      this.reconnecting$.next(false);
      this.pingTimer = setInterval(() => ws.send(JSON.stringify({ type: 'ping' })), 30_000);
      if (wasReconnect) this.reconnected$.next(); // reload sidebar, missed messages, notifications
    };

    ws.onmessage = msg => {
      const data = JSON.parse(msg.data);
      if (data.type === 'pong' || !data.eventId || this.seen.has(data.eventId)) return;
      this.seen.add(data.eventId);
      if (this.seen.size > 5000) this.seen.clear();
      this.zone.run(() => this.events$.next(data));
    };

    ws.onclose = ev => {
      clearInterval(this.pingTimer);
      if (ev.code === 4001) {            // session ended: go to login
        this.token = undefined;
        this.zone.run(() => this.sessionEnded$.next());
        return;
      }
      if (!this.token) return;           // closed on purpose
      this.reconnecting$.next(true);
      const delay = Math.min(30_000, 1000 * 2 ** this.attempt++) + Math.random() * 500;
      setTimeout(() => this.open(), delay);
    };
  }
}
```

If the handshake is refused (invalid token) the browser reports a close with code `1006`; after a few failed
attempts, call `GET /api/v1/auth/session` and go to login on `401`.

## How it works inside (for backend developers)

The API never talks to WebSocket clients. When something changes, it writes the event and its recipients to
the `realtime_outbox` table in the same database transaction and sends `NOTIFY fabula_realtime`. The Socket
Service listens, reads new rows in order and sends each event to the open connections of the recipients.
Recipients are worked out when the event is created, so a removed member stops receiving events at once.
Ended sessions are announced the same way and their connections are closed; a check every 30 seconds also
closes connections whose session expired. Presence is kept by the Socket Service in the `user_presence` table.
Only one Socket Service replica is supported.
