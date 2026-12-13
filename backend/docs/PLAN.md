# Fabula backend: task plan

Scope comes from **PSP_Project_Estimation.pdf** (the reduced scope: 29 Must + 3 Should requirements), with technical rules (API contract, sessions, real-time protocol, data model) from **FABULA_system_description.pdf**.

**Out of scope** (excluded by the estimation doc): shared invitation links / domain verification (FR-ADM-10), invitation management (FR-ADM-02), device registration and push notifications (FR-NOT-03/04), search filters (FR-MSG-09), typing indicator (FR-MSG-10), all Could Have and Won't Have items.

## Tech stack

| Area | Choice |
|---|---|
| Language / runtime | Java 21 |
| Framework | Spring Boot 4 (Spring Web MVC, Spring Security, Spring Data JPA, Validation, Mail) |
| Database | PostgreSQL 16 |
| Migrations | Flyway |
| Real-time | Separate Socket Service module (Spring Boot, WebSocket), fed by the API through PostgreSQL LISTEN/NOTIFY |
| Passwords | Argon2id |
| Sessions | Opaque 256-bit tokens, only SHA-256 hash stored, 12 h sliding expiry (spec 4.2, no JWT) |
| Email | SMTP; Mailpit locally |
| Tests | JUnit 5 + Spring MockMvc against a real PostgreSQL database |
| Local environment | Docker Compose (PostgreSQL, Mailpit, API, Socket Service) |
| CI | GitHub Actions runs the build and all tests on every push |
| API docs | Swagger UI at `/docs` + `docs/API.md` + `docs/REALTIME.md` |
| Frontend | Angular (separate project, consumes this API) |

## Repository
Private GitHub repo: **`aidijarub/fabula-backend`**. One commit (or a small group of commits) per task below, each with its tests.

## Tasks

Status: all 16 tasks are done (each one is a separate commit, "Task N: ...").

1. **Project skeleton and test environment.** Gradle multi-module Spring Boot project, config via env vars, unified error format `{code, message, fieldErrors?}`, `/health`, `X-Client-Version` check (426), Docker Compose (Postgres, Mailpit), JUnit integration tests against a test database, GitHub Actions CI, README with run instructions.
2. **Data model and migrations.** All in-scope entities from spec section 6: User, Workspace, WorkspaceMembership, WorkspaceSettings, Invitation, Session, Channel, ChannelMembership, Message, MessageRevision, MessageMention, Notification, AuditEvent, PasswordResetToken. Constraints: unique email, case-insensitive unique channel names among non-deleted channels, `UNIQUE(channelId, authorUserId, clientMessageId)`, etc.
3. **Authentication core.** Workspace registration (atomic, FR-AUTH-02), login with identical error for unknown email / wrong password, lockout after 5 failures for 10 min with 423 (BR-21), multi-workspace login ticket + workspace selection (FR-AUTH-03), opaque session tokens with 12 h sliding expiry, logout (FR-AUTH-04), auth middleware and `WORKSPACE_MISMATCH` check, RBAC permission helper.
4. **Profile and password.** Get/edit profile, change password (ends other sessions), password rules (BR-18), email immutable (FR-AUTH-05).
5. **Invitations and registration by invitation.** Admin creates individual invite (128-bit token, 7 days, single use, duplicates rejected, audited) and it is emailed (FR-ADM-01, FR-ADM-11). Public endpoints to inspect and accept an invite: new user registers, existing user authenticates (FR-AUTH-01).
6. **Password reset by email** (FR-AUTH-06): 30-min single-use link, same response for unknown emails, all sessions end.
7. **Channels.** Create within quota, my channels (alphabetical, archived separate), browse public with search and member count, join, leave (last manager blocked), edit, archive/restore, delete with typed-name confirmation (FR-CH-01, 03, 04, 07, 08, 09; BR-02, 03, 08, 12).
8. **Channel members and managers.** Add (search active workspace users by name/email), remove, promote/demote, BR-03 safeguards, notifications to affected user (FR-CH-05).
9. **Messages.** Send with idempotent `clientMessageId`, length rules, history with cursor pagination 50 per page and "messages after X" for reconnect gap-filling, edit with revisions and edited label, soft delete with placeholder, moderator delete audited with content, pin/unpin (max 50) and pinned list, `<@userId>` mentions validated against members, "(deactivated)" author flag (FR-MSG-01 to 06, 08).
10. **Search** across the user's channels incl. archived, case-insensitive, newest first, 20 per page, snippet with highlight, min 2 chars (FR-MSG-07).
11. **Unread indicators.** Server-stored read position, mark-as-read endpoint, count of all unread messages per channel (as in the estimation document) excluding own and deleted messages (FR-NOT-01).
12. **Notification center.** Created for channel add/remove, manager change, archive/restore/rename/delete, role change; list (50 + older on request), unread count, mark one/all read, 30-day cleanup (FR-NOT-02).
13. **Administration.** User directory with search/filter and per-user events, role change (BR-17), deactivate/reactivate with sessions killed and manager-replacement rule (FR-ADM-05), audit log with filters and deleted-message content (FR-ADM-07), workspace settings (FR-ADM-08), all-channels view and ghost mode with manager rights but no posting (FR-ADM-09).
14. **Real-time Socket Service.** WebSocket connect with session token, event envelope `{eventId, type, occurredAt, workspaceId, channelId, payload}`, events from spec table 13 (except typing), membership-aware fan-out, connection closed on logout/deactivation/password change, presence online/away/offline (FR-MSG-02, FR-MSG-11).
15. **Scheduled jobs.** Daily purge of deleted message content and old revisions past the audit period, notification cleanup after 30 days, expired session cleanup.
16. **Frontend guide and final verification.** `docs/API.md` (every endpoint with request/response examples, errors, pagination, auth flow), `docs/REALTIME.md` (connecting, events, reconnect strategy), OpenAPI/Swagger UI, seed script with demo workspace and users, and an end-to-end test that walks through the main user journey.

## How you'll verify it works
- `docker compose up` then open `http://localhost:8080/docs` to try every endpoint in the browser.
- `./gradlew test` runs the full automated suite (API + WebSocket tests) against a real database.
- Every commit runs the same tests in GitHub Actions, so you'll see a pass/fail tick next to each one.
- Mailpit at `http://localhost:8025` shows invitation and password-reset emails.
